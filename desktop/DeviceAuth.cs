using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.Win32;

namespace KLMusic.Desktop;

/// 机房授权设备：硬件指纹 + ECDSA 密钥（私钥 DPAPI 加密存本机），后台放行后免登录。
public static class DeviceAuth
{
    private static string KeyPath => Path.Combine(Store.Dir, "device-key.bin");
    private static ECDsa? _key;
    public static string Fingerprint { get; private set; } = "";

    public static void Init()
    {
        Fingerprint = ComputeFingerprint();
        _key = LoadOrCreateKey();
    }

    private static string ComputeFingerprint()
    {
        var parts = new List<string>();
        try
        {
            using var k = Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Cryptography");
            parts.Add(k?.GetValue("MachineGuid")?.ToString() ?? "");
        }
        catch { }
        try
        {
            using var k = Registry.LocalMachine.OpenSubKey(
                @"HARDWARE\DESCRIPTION\System\CentralProcessor\0");
            parts.Add(k?.GetValue("ProcessorNameString")?.ToString() ?? "");
            parts.Add(k?.GetValue("Identifier")?.ToString() ?? "");
        }
        catch { }
        try { parts.Add(Environment.MachineName); } catch { }
        try
        {
            var root = Path.GetPathRoot(Environment.SystemDirectory) ?? "C:\\";
            if (GetVolumeInformation(root, null, 0, out var serial, out _, out _, null, 0))
                parts.Add(serial.ToString("X8"));
        }
        catch { }
        var raw = string.Join("|", parts.Where(p => p.Length > 0));
        if (raw.Length == 0) raw = Environment.MachineName + Environment.UserName;
        return Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes("KLMusicDesktop|" + raw)))
            .ToLowerInvariant();
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool GetVolumeInformation(string root, StringBuilder? volName, int volNameSize,
        out uint serial, out uint maxComp, out uint flags, StringBuilder? fsName, int fsNameSize);

    private static ECDsa LoadOrCreateKey()
    {
        try
        {
            Directory.CreateDirectory(Store.Dir);
            if (File.Exists(KeyPath))
            {
                var plain = DpapiUnprotect(File.ReadAllBytes(KeyPath));
                var e = ECDsa.Create();
                e.ImportPkcs8PrivateKey(plain, out _);
                return e;
            }
        }
        catch { }
        var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        try
        {
            Directory.CreateDirectory(Store.Dir);
            File.WriteAllBytes(KeyPath, DpapiProtect(key.ExportPkcs8PrivateKey()));
        }
        catch { }
        return key;
    }

    // DPAPI（当前用户）P/Invoke，私钥不出本机、拷走文件夹也解不开
    [StructLayout(LayoutKind.Sequential)]
    private struct DataBlob { public int cbData; public IntPtr pbData; }

    [DllImport("crypt32.dll", SetLastError = true)]
    private static extern bool CryptProtectData(ref DataBlob pDataIn, string? desc, IntPtr entropy,
        IntPtr reserved, IntPtr prompt, int flags, ref DataBlob pDataOut);
    [DllImport("crypt32.dll", SetLastError = true)]
    private static extern bool CryptUnprotectData(ref DataBlob pDataIn, IntPtr desc, IntPtr entropy,
        IntPtr reserved, IntPtr prompt, int flags, ref DataBlob pDataOut);
    [DllImport("kernel32.dll")]
    private static extern IntPtr LocalFree(IntPtr h);

    private static byte[] DpapiProtect(byte[] data) => Dpapi(data, true);
    private static byte[] DpapiUnprotect(byte[] data) => Dpapi(data, false);

    private static byte[] Dpapi(byte[] data, bool protect)
    {
        var inBlob = new DataBlob { cbData = data.Length, pbData = Marshal.AllocHGlobal(data.Length) };
        var outBlob = new DataBlob();
        try
        {
            Marshal.Copy(data, 0, inBlob.pbData, data.Length);
            var ok = protect
                ? CryptProtectData(ref inBlob, "KLMusic", IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, 0, ref outBlob)
                : CryptUnprotectData(ref inBlob, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, 0, ref outBlob);
            if (!ok) throw new InvalidOperationException("DPAPI 失败");
            var result = new byte[outBlob.cbData];
            Marshal.Copy(outBlob.pbData, result, 0, result.Length);
            return result;
        }
        finally
        {
            Marshal.FreeHGlobal(inBlob.pbData);
            if (outBlob.pbData != IntPtr.Zero) LocalFree(outBlob.pbData);
        }
    }

    public sealed record DeviceStatus(string Status, string Message);

    /// 向服务器登记/查询本设备状态：pending | approved | revoked | conflict
    public static async Task<DeviceStatus> RequestStatus()
    {
        var pub = Convert.ToBase64String(_key!.ExportSubjectPublicKeyInfo());
        using var doc = await Server.Send(HttpMethod.Post, "/api/desktop/device/request", new
        {
            fingerprint = Fingerprint,
            publicKey = pub,
            deviceName = Environment.MachineName,
            appVersion = Server.AppVersion,
        }, auth: false);
        var r = doc.RootElement;
        return new DeviceStatus(Server.GetStr(r, "status"), Server.GetStr(r, "message"));
    }

    /// 已放行设备免登录：challenge + 签名换受限 token
    public static async Task<bool> TryDeviceLogin()
    {
        using var cdoc = await Server.Send(HttpMethod.Post, "/api/desktop/device/challenge",
            new { fingerprint = Fingerprint }, auth: false);
        var nonce = Server.GetStr(cdoc.RootElement, "nonce");
        if (string.IsNullOrEmpty(nonce)) return false;
        var sig = _key!.SignData(Encoding.UTF8.GetBytes(nonce), HashAlgorithmName.SHA256,
            DSASignatureFormat.IeeeP1363FixedFieldConcatenation);
        using var doc = await Server.Send(HttpMethod.Post, "/api/desktop/device/auth", new
        {
            fingerprint = Fingerprint,
            nonce,
            signature = Convert.ToBase64String(sig),
        }, auth: false);
        var r = doc.RootElement;
        var token = Server.GetStr(r, "token");
        if (string.IsNullOrEmpty(token)) return false;
        Server.Token = token;
        Server.RestrictedDevice = true;
        Server.ApplyUser(r);
        if (r.TryGetProperty("developerCredit", out var d) && d.ValueKind == JsonValueKind.True)
            Server.DeveloperCredit = true;
        return true;
    }
}
