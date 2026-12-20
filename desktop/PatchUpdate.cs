using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json;

namespace KLMusic.Desktop;

// 差分更新（1.0.12 起，像手机版）：哪里改了只下哪里，不下整包。
// 服务器 /apk/ 下与整包并排三件套：
//   KLMusic-Desktop-<ver>.zip              整包（兜底）
//   KLMusic-Desktop-<ver>.manifest.zip     内含 manifest.json 全文件清单+各旧版增量包信息
//                                          (服务器 /apk/ 只放行 zip 等扩展名，清单用 zip 包裹)
//   KLMusic-Desktop-patch-<from>-to-<to>.zip  只含改动文件
// 流程：拉清单 -> 找当前版本增量包 -> 多线程下载 -> 验增量包 sha256 ->
// 复制当前安装目录到临时 staging -> 覆盖改动/删除已删文件 ->
// 按清单逐文件验 staging 全部哈希 -> 全对才交给 --apply-update 落盘。
// 任一步失败返回 null，调用方回退整包下载，绝不装半成品。
public static class PatchUpdate
{
    public const string DeletedListName = ".kl-apply-deleted.json";

    private static readonly HttpClient Http = Create();
    private static HttpClient Create()
    {
        var c = new HttpClient { Timeout = TimeSpan.FromSeconds(30) };
        c.DefaultRequestHeaders.UserAgent.ParseAdd($"KLMusic-Desktop/{Server.AppVersion} (Windows)");
        return c;
    }

    public static string Sha256File(string path)
    {
        using var fs = File.OpenRead(path);
        return Convert.ToHexString(SHA256.HashData(fs)).ToLowerInvariant();
    }

    private static bool SafeRel(string rel) =>
        !string.IsNullOrWhiteSpace(rel) && !Path.IsPathRooted(rel) &&
        !rel.Split('/', '\\').Contains("..");

    private static string JoinRel(string root, string rel) =>
        Path.Combine(root, rel.Replace('/', Path.DirectorySeparatorChar));

    /// <summary>尝试差分更新。成功返回已校验的 staging 目录，失败返回 null（回退整包）。</summary>
    public static async Task<string?> TryPrepareStagingAsync(
        string fullZipUrl, string targetVersion, Action<string> progress)
    {
        try
        {
            if (!fullZipUrl.EndsWith(".zip", StringComparison.OrdinalIgnoreCase)) return null;
            var manifestUrl = fullZipUrl[..^4] + ".manifest.zip";
            progress("正在检查差分更新…");
            string json;
            using (var resp = await Http.GetAsync(manifestUrl))
            {
                if (!resp.IsSuccessStatusCode) return null;
                var bytes = await resp.Content.ReadAsByteArrayAsync();
                using var ms = new MemoryStream(bytes);
                using var za = new ZipArchive(ms, ZipArchiveMode.Read);
                var entry = za.GetEntry("manifest.json") ?? za.Entries.FirstOrDefault();
                if (entry == null) return null;
                using var sr = new StreamReader(entry.Open());
                json = await sr.ReadToEndAsync();
            }
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;
            if (Server.GetStr(root, "version") != targetVersion) return null;
            if (!root.TryGetProperty("files", out var filesEl) ||
                !root.TryGetProperty("patches", out var patchesEl)) return null;

            var manifest = new Dictionary<string, (long size, string sha)>();
            foreach (var f in filesEl.EnumerateArray())
            {
                var p = Server.GetStr(f, "path");
                if (SafeRel(p)) manifest[p] = (Server.GetLong(f, "size"), Server.GetStr(f, "sha256"));
            }
            if (manifest.Count == 0) return null;

            JsonElement patch = default;
            var found = false;
            foreach (var p in patchesEl.EnumerateArray())
                if (Server.GetStr(p, "from") == Server.AppVersion) { patch = p.Clone(); found = true; break; }
            if (!found) return null;

            var patchUrl = Server.GetStr(patch, "url");
            if (patchUrl.StartsWith("/")) patchUrl = Server.Base + patchUrl;
            if (!patchUrl.StartsWith("https://", StringComparison.OrdinalIgnoreCase)) return null;
            var patchSha = Server.GetStr(patch, "sha256");
            var patchSize = Server.GetLong(patch, "size");
            if (patchSha.Length != 64 || patchSize <= 0) return null;

            var changed = new List<string>();
            if (patch.TryGetProperty("changed", out var ch))
                foreach (var c in ch.EnumerateArray())
                    if (c.GetString() is { } s && SafeRel(s)) changed.Add(s);
            var deleted = new List<string>();
            if (patch.TryGetProperty("deleted", out var del))
                foreach (var c in del.EnumerateArray())
                    if (c.GetString() is { } s && SafeRel(s)) deleted.Add(s);

            progress($"差分更新：只下载改动的 {changed.Count} 个文件（{patchSize / 1048576.0:F1} MB），不下整包");
            var tmp = Path.Combine(Path.GetTempPath(), $"KLMusic-patch-{targetVersion}");
            Directory.CreateDirectory(tmp); // 不删 tmp：patch.zip.part/.klstate 留作断点续传
            var patchZip = Path.Combine(tmp, "patch.zip");
            await MultiDownload.DownloadAsync(patchUrl, patchZip, progress);
            if (new FileInfo(patchZip).Length != patchSize ||
                !string.Equals(Sha256File(patchZip), patchSha, StringComparison.OrdinalIgnoreCase))
            { progress("差分包校验失败，改走整包更新…"); return null; }

            var patchDir = Path.Combine(tmp, "patch");
            if (Directory.Exists(patchDir)) Directory.Delete(patchDir, true);
            ZipFile.ExtractToDirectory(patchZip, patchDir);
            // 改动文件逐个对清单哈希
            foreach (var rel in changed)
            {
                var f = JoinRel(patchDir, rel);
                if (!manifest.TryGetValue(rel, out var want) || !File.Exists(f) ||
                    new FileInfo(f).Length != want.size ||
                    !string.Equals(Sha256File(f), want.sha, StringComparison.OrdinalIgnoreCase))
                { progress("差分文件校验失败，改走整包更新…"); return null; }
            }

            // staging = 当前安装目录副本 + 改动 - 已删
            progress("正在组装新版本…");
            var staging = Path.Combine(tmp, "staging");
            if (Directory.Exists(staging)) Directory.Delete(staging, true);
            CopyTree(AppContext.BaseDirectory, staging);
            foreach (var rel in changed)
            {
                var dst = JoinRel(staging, rel);
                Directory.CreateDirectory(Path.GetDirectoryName(dst)!);
                File.Copy(JoinRel(patchDir, rel), dst, true);
            }
            foreach (var rel in deleted)
            {
                var f = JoinRel(staging, rel);
                if (File.Exists(f)) File.Delete(f);
            }
            // 已删清单留给 --apply-update 落盘时同步删除安装目录里的旧文件
            await File.WriteAllTextAsync(Path.Combine(staging, DeletedListName),
                JsonSerializer.Serialize(deleted));

            // 全量校验：staging 里清单每个文件哈希必须对上（防本地文件被改/损坏）
            progress("正在校验全部文件…");
            foreach (var (rel, want) in manifest)
            {
                var f = JoinRel(staging, rel);
                if (!File.Exists(f) || new FileInfo(f).Length != want.size ||
                    !string.Equals(Sha256File(f), want.sha, StringComparison.OrdinalIgnoreCase))
                { progress("本地文件与清单不一致，改走整包更新…"); return null; }
            }
            progress("差分更新校验通过，正在重启到新版本…");
            return staging;
        }
        catch
        {
            progress("差分更新不可用，改走整包更新…");
            return null;
        }
    }

    public static void CopyTree(string src, string dst)
    {
        Directory.CreateDirectory(dst);
        foreach (var f in Directory.GetFiles(src))
        {
            var name = Path.GetFileName(f);
            if (name.Equals("klmusic-launch.log", StringComparison.OrdinalIgnoreCase)) continue;
            File.Copy(f, Path.Combine(dst, name), true);
        }
        foreach (var d in Directory.GetDirectories(src))
            CopyTree(d, Path.Combine(dst, Path.GetFileName(d)));
    }

    /// <summary>--apply-update 入口：等旧进程退出，把 staging 覆盖到安装目录再启动。
    /// 返回 true 表示已处理（调用方直接退出）。覆盖失败则直接启动 staging 里的新版兜底。</summary>
    public static bool TryApplyUpdate(string[] args)
    {
        var i = Array.IndexOf(args, "--apply-update");
        if (i < 0 || i + 2 >= args.Length) return false;
        var target = args[i + 1];
        _ = int.TryParse(args[i + 2], out var pid);
        try
        {
            if (pid > 0)
            {
                try
                {
                    using var old = System.Diagnostics.Process.GetProcessById(pid);
                    // 旧进程关窗后可能被播放器原生线程拖住不退出（下完没安装的根源）：
                    // 等 15 秒还不退就结束它，否则文件被锁、覆盖必然失败。
                    if (!old.WaitForExit(15000))
                    {
                        try { old.Kill(true); } catch { try { old.Kill(); } catch { } }
                        old.WaitForExit(10000);
                    }
                }
                catch { }
            }
            var staging = AppContext.BaseDirectory.TrimEnd(Path.DirectorySeparatorChar);
            if (!string.Equals(Path.GetFullPath(staging), Path.GetFullPath(target),
                    StringComparison.OrdinalIgnoreCase))
            {
                for (int attempt = 0; ; attempt++)
                {
                    try { CopyTree(staging, target); break; }
                    catch when (attempt < 9) { System.Threading.Thread.Sleep(1000); }
                }
                var delFile = Path.Combine(staging, DeletedListName);
                if (File.Exists(delFile))
                {
                    var deleted = JsonSerializer.Deserialize<List<string>>(
                        File.ReadAllText(delFile)) ?? new();
                    foreach (var rel in deleted)
                        if (SafeRel(rel))
                        {
                            var f = JoinRel(target, rel);
                            if (File.Exists(f)) File.Delete(f);
                        }
                    var marker = Path.Combine(target, DeletedListName);
                    if (File.Exists(marker)) File.Delete(marker);
                }
            }
            var exe = Path.Combine(target, "KLMusic.exe");
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
            { FileName = exe, UseShellExecute = true, WorkingDirectory = target });
        }
        catch
        {
            // 安装目录不可写（如 Program Files 无权限）：直接跑 staging 新版，不让用户没得用
            try
            {
                var exe = Path.Combine(AppContext.BaseDirectory, "KLMusic.exe");
                System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                { FileName = exe, UseShellExecute = true, WorkingDirectory = AppContext.BaseDirectory });
            }
            catch { }
        }
        return true;
    }
}
