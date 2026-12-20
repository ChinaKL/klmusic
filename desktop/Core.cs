using System.Net;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace KLMusic.Desktop;

public sealed class Song
{
public string Id { get; set;} = "";
public string Title { get; set;} = "";
public string Artist { get; set;} = "";
public string Album { get; set;} = "";
public int DurationSec { get; set;}
public string Cover { get; set;} = "";
public string Source { get; set;} = "";
public string Url { get; set;} = "";
public string Hash { get; set;} = "";
public string Key => $"{Source}:{Id}:{Title}|{Artist}";
public string DurationText => DurationSec > 0? $"{DurationSec / 60}:{DurationSec % 60:00}": "--:--";
public Song Clone() => (Song)MemberwiseClone();
}

public sealed class Playlist
{
public long Id { get; set;}
public string Name { get; set;} = "";
public string Kind { get; set;} = "";
public List<Song> Songs { get; set;} = new();
}

public sealed class LyricLine
{
public double Time { get; set;}
public string Text { get; set;} = "";
}

public sealed class AppSettings
{
public string Theme { get; set;} = "light"; // 默认白色
public bool LightDefaultApplied { get; set;}
public double LyricScale { get; set;} = 1.0; // dark | light
public double Volume { get; set;} = 0.8;
public bool ScreenLyrics { get; set;}
public bool AutoStart { get; set;} = true; // 开机自启动后台保活
public bool ScreenLyricsLocked { get; set;}
public double ScreenLyricsX { get; set;} = -1;
public double ScreenLyricsY { get; set;} = -1;
public double ScreenLyricsScale { get; set;} = 1.0; // 屏幕歌词大小 0.6-4.0（窗口最高占屏高60%）
public double ScreenLyricsNextRatio { get; set;} = 0.85; // 未读(下一句)相对已读大小 0.5-1.0，最大同大
public string PlayMode { get; set;} = "sequence"; // sequence|shuffle|repeat1
public Dictionary<string, double> LyricOffsets { get; set;} = new();
public string LastNoticeId { get; set;} = "";
public string LastUpdateNotified { get; set;} = "";
public List<string> SearchHistory { get; set;} = new(); // 搜索历史（本机，最多20条）
}

public static class Store
{
public static string Dir => Path.Combine(
Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "KLMusic");
public static string SettingsPath => Path.Combine(Dir, "settings.json");
public static AppSettings Settings { get; private set;} = new();

public static void Load()
{
try
{
Directory.CreateDirectory(Dir);
if (File.Exists(SettingsPath))
Settings = JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(SettingsPath))?? new();
}
catch { Settings = new();}
if (!Settings.LightDefaultApplied)
{
// 1.0.11 起默认白色：旧设置一次性切到白色，之后用户手动切换照常记住
Settings.Theme = "light";
Settings.LightDefaultApplied = true;
Save();
}
}

public static void Save()
{
try
{
Directory.CreateDirectory(Dir);
var tmp = SettingsPath + ".tmp";
File.WriteAllText(tmp, JsonSerializer.Serialize(Settings));
File.Move(tmp, SettingsPath, true);
}
catch {}
}

public static void BackupPlaylists(List<Playlist> playlists)
{
// 已授权设备只用本机歌单，绝不写/读管理员云端歌单备份
if (Server.RestrictedDevice) { SaveLocalPlaylists(playlists); return; }
try
{
Directory.CreateDirectory(Dir);
File.WriteAllText(Path.Combine(Dir, "playlists-backup.json"),
JsonSerializer.Serialize(playlists, new JsonSerializerOptions { WriteIndented = true}));
}
catch {}
}

public static string LocalPlaylistsPath => Path.Combine(Dir, "playlists-device.json");

public static List<Playlist> LoadLocalPlaylists()
{
try
{
if (File.Exists(LocalPlaylistsPath))
return JsonSerializer.Deserialize<List<Playlist>>(File.ReadAllText(LocalPlaylistsPath)) ?? new();
}
catch {}
return new();
}

public static void SaveLocalPlaylists(List<Playlist> playlists)
{
try
{
Directory.CreateDirectory(Dir);
var tmp = LocalPlaylistsPath + ".tmp";
File.WriteAllText(tmp, JsonSerializer.Serialize(playlists,
new JsonSerializerOptions { WriteIndented = true }));
File.Move(tmp, LocalPlaylistsPath, true);
}
catch {}
}
}

public sealed class ApiException: Exception
{
public int Status { get;}
public ApiException(int status, string message): base(message) { Status = status;}
}


/// 统一断联检测：网络/服务器状态一处判定，顶部横幅与各入口提示共用。
/// 只做断联提示，不做离线模式。
public static class NetWatch
{
public static bool? Online { get; private set; } // null=还没测出
public static bool IsOffline => Online == false;
public static string OfflineText { get; private set; } = "网络已断开 / 服务器连接失败";
public const string DisconnectHint = "网络已断开 / 服务器连接失败，请检查网络后重试";
public static event Action<bool, bool>? Changed; // (online, wasOffline)
private static readonly object Gate = new();

public static void SetOnline()
{
if (Environment.GetEnvironmentVariable("KL_TEST_OFFLINE") == "1") return; // 截图验证断联横幅
bool fire, was;
lock (Gate) { was = Online == false; fire = Online != true; Online = true; }
if (fire) Changed?.Invoke(true, was);
}
public static void SetOffline(string? text = null)
{
bool fire;
lock (Gate)
{
if (!string.IsNullOrEmpty(text)) OfflineText = text;
fire = Online != false;
Online = false;
}
if (fire) Changed?.Invoke(false, false);
}
public static bool IsNetworkError(Exception ex) => ex switch
{
HttpRequestException => true,
TaskCanceledException => true,
TimeoutException => true,
System.Net.Sockets.SocketException => true,
ApiException a => a.Status >= 500,
_ => ex.InnerException != null && IsNetworkError(ex.InnerException),
};
/// 把异常翻成中文提示：断联明确说断联，服务器业务错误保留原文，
/// 其余不把原始异常（英文）甩给用户。
public static string Friendly(Exception ex, string action)
{
if (IsNetworkError(ex)) { SetOffline(); return $"{action}失败：{DisconnectHint}"; }
if (ex is ApiException) return $"{action}失败：{ex.Message}";
return $"{action}失败，请稍后重试";
}
public static async Task<bool> Probe()
{
try
{
if (!System.Net.NetworkInformation.NetworkInterface.GetIsNetworkAvailable())
{ SetOffline("网络已断开"); return false; }
using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(4));
using var req = new HttpRequestMessage(HttpMethod.Get, Server.Base + "/health");
req.Headers.Add("X-App-Key", AppKeyProvider.Key);
using var resp = await Server.Raw.SendAsync(req, cts.Token);
if (resp.IsSuccessStatusCode) { SetOnline(); return true; }
SetOffline("服务器连接失败"); return false;
}
catch { SetOffline(); return false; }
}
}

public static class Server
{
public const string Base = "https://klmusic.example.com";
public const string AppVersion = "1.0.21";
public static string? Token;
public static bool RestrictedDevice;
public static bool DeveloperCredit;
public static string Username = "";
public static string Nickname = "";
public static string Avatar = "";
/// 电脑版账号昵称 = 设备名
public static string DeviceNickname =>
string.IsNullOrWhiteSpace(Environment.MachineName) ? "本机设备" : Environment.MachineName;
public static string DeviceInfo =>
$"设备名 {DeviceNickname} · {Environment.OSVersion.VersionString}";

private static readonly HttpClient Http = CreateClient();
private static HttpClient CreateClient()
{
var h = new HttpClientHandler { AutomaticDecompression = DecompressionMethods.All};
var c = new HttpClient(h) { Timeout = System.Threading.Timeout.InfiniteTimeSpan};
c.DefaultRequestHeaders.UserAgent.ParseAdd($"KLMusic-Desktop/{AppVersion} (Windows)");
return c;
}

public static async Task<JsonDocument> Send(HttpMethod method, string path, object? body = null,
bool auth = true, int timeoutSec = 30)
{
using var req = new HttpRequestMessage(method, Base + path);
req.Headers.Add("X-App-Key", AppKeyProvider.Key);
if (auth &&!string.IsNullOrEmpty(Token))
req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", Token);
if (body!= null)
req.Content = new StringContent(JsonSerializer.Serialize(body), Encoding.UTF8, "application/json");
using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(timeoutSec));
HttpResponseMessage resp; string text;
try
{
resp = await Http.SendAsync(req, cts.Token);
text = await resp.Content.ReadAsStringAsync(cts.Token);
}
catch (Exception ex) when (NetWatch.IsNetworkError(ex))
{ NetWatch.SetOffline(); throw; }
// 服务器 5xx 算断联，不误报已恢复；4xx 是业务错误，说明服务器通着
if ((int)resp.StatusCode >= 500) NetWatch.SetOffline("服务器连接失败");
else NetWatch.SetOnline();
using var _resp = resp;
JsonDocument doc;
try { doc = JsonDocument.Parse(string.IsNullOrWhiteSpace(text)? "{}": text);}
catch { throw new ApiException((int)resp.StatusCode, $"服务器返回异常（{(int)resp.StatusCode}）");}
if (!resp.IsSuccessStatusCode)
{
var err = GetStr(doc.RootElement, "error");
doc.Dispose();
throw new ApiException((int)resp.StatusCode,
string.IsNullOrEmpty(err)? $"请求失败（{(int)resp.StatusCode}）": err);
}
return doc;
}

public static string GetStr(JsonElement e, string name) =>
e.ValueKind == JsonValueKind.Object && e.TryGetProperty(name, out var v)
? v.ValueKind == JsonValueKind.String? v.GetString()?? "": v.ToString()
: "";

public static long GetLong(JsonElement e, string name) =>
e.ValueKind == JsonValueKind.Object && e.TryGetProperty(name, out var v) && v.TryGetInt64(out var n)? n: 0;

public static void ApplyUser(JsonElement root)
{
if (RestrictedDevice)
{
// 已授权设备不显示管理员账号：昵称用设备名，账号/头像清空
Username = "";
Nickname = DeviceNickname;
Avatar = "";
if (root.TryGetProperty("developerCredit", out var dd) && dd.ValueKind == JsonValueKind.True)
DeveloperCredit = true;
return;
}
if (root.TryGetProperty("user", out var u))
{
Username = GetStr(u, "username");
Nickname = GetStr(u, "nickname");
Avatar = GetStr(u, "avatar");
if (Avatar.StartsWith("/")) Avatar = Base + Avatar;
}
if (root.TryGetProperty("developerCredit", out var d) && d.ValueKind == JsonValueKind.True)
DeveloperCredit = true;
}

public static async Task<List<Playlist>> GetPlaylists()
{
// 已授权设备：只读本机歌单/收藏，不拉管理员的云端歌单
if (RestrictedDevice) return Store.LoadLocalPlaylists();
using var doc = await Send(HttpMethod.Get, "/api/playlists");
var list = new List<Playlist>();
if (doc.RootElement.TryGetProperty("playlists", out var arr))
foreach (var p in arr.EnumerateArray())
{
var pl = new Playlist { Id = GetLong(p, "id"), Name = GetStr(p, "name"), Kind = GetStr(p, "kind")};
if (p.TryGetProperty("songs", out var songs))
foreach (var s in songs.EnumerateArray()) pl.Songs.Add(ParseSong(s));
list.Add(pl);
}
return list;
}

public static Song ParseSong(JsonElement s) => new()
{
Id = GetStr(s, "id") is var _id && _id.Length > 0 ? _id : GetStr(s, "rid"),
Title = GetStr(s, "title") is var _t && _t.Length > 0 ? _t : GetStr(s, "name"),
Artist = GetStr(s, "artist") is var _a && _a.Length > 0 ? _a : GetStr(s, "singer"),
Album = GetStr(s, "album"),
DurationSec = (int)GetLong(s, "durationSec") is var d && d > 0? (int)d: (int)GetLong(s, "duration"),
Cover = GetStr(s, "cover") is var _c && _c.Length > 0 ? _c : GetStr(s, "pic"),
Source = GetStr(s, "source"),
Url = GetStr(s, "url"),
Hash = GetStr(s, "hash"),
};

public static object SongJson(Song s) => new
{
id = s.Id, rid = s.Id, title = s.Title, artist = s.Artist, album = s.Album,
durationSec = s.DurationSec, cover = s.Cover, source = s.Source,
url = "", hash = s.Hash,
};

public static async Task<Playlist> CreatePlaylist(string name, List<Song> songs)
{
if (RestrictedDevice)
{
var local = Store.LoadLocalPlaylists();
var created = new Playlist
{
Id = (local.Count == 0 ? 0 : local.Max(p => p.Id)) + 1,
Name = name,
Kind = name is "我的收藏" or "我喜欢的音乐" ? "favorites" : "",
Songs = songs,
};
local.Add(created);
Store.SaveLocalPlaylists(local);
return created;
}
using var doc = await Send(HttpMethod.Post, "/api/playlists",
new { name, songs = songs.Select(SongJson).ToArray()});
var root = doc.RootElement;
var p = root.TryGetProperty("playlist", out var pl)? pl: root;
return new Playlist { Id = GetLong(p, "id"), Name = name, Songs = songs};
}

public static async Task UpdatePlaylist(Playlist pl)
{
if (RestrictedDevice)
{
var local = Store.LoadLocalPlaylists();
var i = local.FindIndex(p => p.Id == pl.Id);
if (i >= 0) local[i] = pl; else local.Add(pl);
Store.SaveLocalPlaylists(local);
return;
}
using var doc = await Send(HttpMethod.Put, $"/api/playlists/{pl.Id}",
new { name = pl.Name, songs = pl.Songs.Select(SongJson).ToArray()});
}

public static async Task DeletePlaylist(long id)
{
if (RestrictedDevice)
{
var local = Store.LoadLocalPlaylists();
local.RemoveAll(p => p.Id == id);
Store.SaveLocalPlaylists(local);
return;
}
using var doc = await Send(HttpMethod.Delete, $"/api/playlists/{id}");
}

public static async Task<(bool has, string version, string url, string sha, string notes, bool mandatory)> CheckUpdate()
{
using var doc = await Send(HttpMethod.Get, $"/api/desktop/update?version={AppVersion}", auth: false);
var r = doc.RootElement;
return (r.TryGetProperty("hasUpdate", out var h) && h.ValueKind == JsonValueKind.True,
GetStr(r, "version"), GetStr(r, "url"), GetStr(r, "sha256"), GetStr(r, "notes"),
r.TryGetProperty("mandatory", out var m) && m.ValueKind == JsonValueKind.True);
}

public static async Task<(bool has, string version, string url, string sha, string notes, bool mandatory)> CheckPublicUpdate()
{
try
{
using var doc = await Send(HttpMethod.Get, "/api/public/versions", auth: false);
var r = doc.RootElement;
#if WINLATOR
var channel = "winlator";
#else
var channel = "desktop";
#endif
if (!r.TryGetProperty("versions", out var vs) || !vs.TryGetProperty(channel, out var v))
return (false, "", "", "", "", false);
var version = GetStr(v, "versionName");
var has = Version.TryParse(version, out var nv) && Version.TryParse(AppVersion, out var cv) && nv > cv;
return (has, version, GetStr(v, "url"), GetStr(v, "sha256"), "新版本已发布，可在官网下载", false);
}
catch { return (false, "", "", "", "", false); }
}

public static async Task<(string id, string title, string body)?> GetNotice()
{
try
{
using var doc = await Send(HttpMethod.Get, "/api/notice", auth: false);
var r = doc.RootElement;
if (!r.TryGetProperty("notice", out var n)) return null;
var title = GetStr(n, "title");
var body = GetStr(n, "body");
if (string.IsNullOrEmpty(body)) body = GetStr(n, "content");
if (string.IsNullOrEmpty(title) && string.IsNullOrEmpty(body)) return null;
var id = GetStr(n, "id") + "|" + Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(title + body)))[..16];
return (id, title, body);
}
catch { return null;}
}

public static async Task<long> WaitEvents(long since, CancellationToken ct)
{
using var req = new HttpRequestMessage(HttpMethod.Get, $"{Base}/api/events?since={since}");
req.Headers.Add("X-App-Key", AppKeyProvider.Key);
if (!string.IsNullOrEmpty(Token))
req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", Token);
HttpResponseMessage resp; string text;
try
{
resp = await Http.SendAsync(req, ct);
text = await resp.Content.ReadAsStringAsync(ct);
}
catch (HttpRequestException) { NetWatch.SetOffline(); throw; }
using var _r = resp;
if ((int)resp.StatusCode >= 500) NetWatch.SetOffline("服务器连接失败");
else if (resp.IsSuccessStatusCode) NetWatch.SetOnline();
using var doc = JsonDocument.Parse(text);
return GetLong(doc.RootElement, "seq");
}

public static HttpClient Raw => Http;
}

public static class Match
{
private static readonly string[] VariantWords =
{
"dj", "remix", "live", "演唱会", "翻唱", "cover", "伴奏", "伤感", "加速", "慢速",
"变速", "氛围", "试听", "片段", "纯音乐", "清唱", "钢琴版", "吉他版", "女声版",
"男声版", "抖音版", "karaoke", "ktv", "instrumental",
};

public static string Normalize(string s)
{
s = Regex.Replace(s?? "", @"[\s\-_·・,，。!！?？:：;；'""“”‘’/\\|]+", "");
return s.ToLowerInvariant();
}

public static string CoreTitle(string title)
{
var t = title?? "";
t = Regex.Replace(t, @"[（(\]]*(影视|电视剧|电影|主题曲|片尾曲|插曲|ost)[^）)】\]]*[）)】\]]",
"", RegexOptions.IgnoreCase);
return Normalize(t);
}

public static bool HasVariant(string title)
{
var t = (title?? "").ToLowerInvariant();
return VariantWords.Any(w => w.All(c => c < 128) ? Regex.IsMatch(t, $@"(?<![a-z]){Regex.Escape(w)}(?![a-z])") : t.Contains(w));
}

/// 完整版原唱：歌名核心一致 + 歌手一致 + 时长差<=5秒（未知时长放行但降权），变体标记拒绝。
public static bool IsExactOriginal(Song want, Song cand)
{
if (HasVariant(cand.Title) &&!HasVariant(want.Title)) return false;
if (CoreTitle(want.Title)!= CoreTitle(cand.Title)) return false;
var wa = (want.Artist ?? "").Split(new[] { '/', '&', '、', ',' }, StringSplitOptions.RemoveEmptyEntries).Select(Normalize).Where(a => a.Length > 0).ToArray();
var ca = Normalize(cand.Artist);
if (wa.Length > 0 &&!wa.Any(a => a.Length > 0 && ca.Contains(a))) return false;
if (want.DurationSec > 0 && cand.DurationSec > 0 &&
Math.Abs(want.DurationSec - cand.DurationSec) > 5) return false;
return true;
}

/// 歌词核心歌名：剥括号后缀与 feat.，与手机版 kllyrics 一致
public static string LyricCoreTitle(string title)
{
var t = title ?? "";
t = Regex.Replace(t, @"[（(\[【][^）)\]】]*[）)\]】]", "");
t = Regex.Replace(t, @"(?i)\b(feat\.?|ft\.?|with)\b.*$", "");
return CoreTitle(t);
}

private static string[] ArtistTokens(string artist) =>
(artist ?? "").Split(new[] { '/', '&', '、', ',', '，', ';', '；' },
StringSplitOptions.RemoveEmptyEntries)
.Select(Normalize).Where(a => a.Length > 0).ToArray();

/// 歌词放宽（手机版规则）：核心歌名一致、歌手大体一致（任一艺人命中）、
/// 时长差<=15秒或未知，变体标记严拦，投票只优选不淘汰。
public static bool LyricAcceptable(Song want, Song cand)
{
if (HasVariant(cand.Title) &&!HasVariant(want.Title)) return false;
if (LyricCoreTitle(want.Title)!= LyricCoreTitle(cand.Title)) return false;
var wa = ArtistTokens(want.Artist); var ca = ArtistTokens(cand.Artist);
if (wa.Length > 0 && ca.Length > 0 &&
!wa.Any(a => ca.Any(b => b.Contains(a) || a.Contains(b)))) return false;
if (want.DurationSec > 0 && cand.DurationSec > 0 &&
Math.Abs(want.DurationSec - cand.DurationSec) > 15) return false;
return true;
}

/// 第二轮兜底：歌名核心互含、歌手任一命中、时长差<=30秒，变体仍严拦
public static bool LyricAcceptableLoose(Song want, Song cand)
{
if (HasVariant(cand.Title) &&!HasVariant(want.Title)) return false;
var wt = LyricCoreTitle(want.Title); var ct = LyricCoreTitle(cand.Title);
if (wt.Length == 0 || ct.Length == 0 || !(ct.Contains(wt) || wt.Contains(ct))) return false;
var wa = ArtistTokens(want.Artist); var ca = ArtistTokens(cand.Artist);
if (wa.Length > 0 && ca.Length > 0 &&
!wa.Any(a => ca.Any(b => b.Contains(a) || a.Contains(b)))) return false;
if (want.DurationSec > 0 && cand.DurationSec > 0 &&
Math.Abs(want.DurationSec - cand.DurationSec) > 30) return false;
return true;
}
}
