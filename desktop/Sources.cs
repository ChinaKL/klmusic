using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace KLMusic.Desktop;

public static class Sources
{
    private const string MobileUa =
        "Mozilla/5.0 (Linux; Android 14; PJZ110) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";
    private static readonly HttpClient Http = Create();
    private static HttpClient Create()
    {
        var c = new HttpClient(new HttpClientHandler { AutomaticDecompression = DecompressionMethods.All })
        { Timeout = TimeSpan.FromSeconds(20) };
        c.DefaultRequestHeaders.UserAgent.ParseAdd(MobileUa);
        return c;
    }

    private static async Task<string> Get(string url, string? referer = null, string? cookie = null, int timeoutSec = 20)
    {
        using var req = new HttpRequestMessage(HttpMethod.Get, url);
        if (referer != null) req.Headers.Referrer = new Uri(referer);
        if (cookie != null) req.Headers.Add("Cookie", cookie);
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(timeoutSec));
        try
        {
            using var resp = await Http.SendAsync(req, cts.Token);
            resp.EnsureSuccessStatusCode();
            return await resp.Content.ReadAsStringAsync();
        }
        catch when (url.StartsWith("https://"))
        {
            // Wine/Box64 下 TLS 偶发失败，http 兜底（歌词/搜索等公开接口）
            using var req2 = new HttpRequestMessage(HttpMethod.Get, "http://" + url[8..]);
            if (referer != null) req2.Headers.Referrer = new Uri(referer);
            if (cookie != null) req2.Headers.Add("Cookie", cookie);
            using var cts2 = new CancellationTokenSource(TimeSpan.FromSeconds(timeoutSec));
            using var resp2 = await Http.SendAsync(req2, cts2.Token);
            resp2.EnsureSuccessStatusCode();
            return await resp2.Content.ReadAsStringAsync();
        }
    }

    private static string Clean(string s) =>
        WebUtility.HtmlDecode(Regex.Replace(s ?? "", "<[^>]+>", "")).Trim();

    private static string S(JsonElement e, string n) => Server.GetStr(e, n);
    private static int I(JsonElement e, string n) =>
        int.TryParse(Server.GetStr(e, n), out var v) ? v : (int)Server.GetLong(e, n);

    // ---------- 酷我 ----------
    public static async Task<List<Song>> KuwoSearch(string keyword, int limit = 30)
    {
        var url = "https://search.kuwo.cn/r.s?client=kt&vipver=1&ft=music&encoding=utf8&rformat=json&mobi=1" +
                  $"&pn=0&rn={limit}&all={Uri.EscapeDataString(keyword)}";
        var text = await Get(url);
        using var doc = JsonDocument.Parse(text);
        var list = new List<Song>();
        if (!doc.RootElement.TryGetProperty("abslist", out var arr)) return list;
        foreach (var it in arr.EnumerateArray())
        {
            var rid = S(it, "MUSICRID").Replace("MUSIC_", "");
            if (string.IsNullOrEmpty(rid)) rid = S(it, "DC_TARGETID");
            var title = Clean(S(it, "SONGNAME"));
            if (string.IsNullOrEmpty(title)) title = Clean(S(it, "NAME"));
            var artist = Clean(S(it, "ARTIST"));
            if (string.IsNullOrEmpty(artist)) artist = Clean(S(it, "FARTIST"));
            var pic = S(it, "web_albumpic_short").Trim();
            list.Add(new Song
            {
                Id = rid, Title = title, Artist = artist, Album = Clean(S(it, "ALBUM")),
                DurationSec = I(it, "DURATION"), Source = "kuwo",
                Cover = string.IsNullOrEmpty(pic) ? "" : "https://img1.kuwo.cn/star/albumcover/" + pic,
            });
        }
        return list.Where(s => s.Title.Length > 0 && s.Id.Length > 0).ToList();
    }

    public static async Task<string?> KuwoPlayUrl(string rid)
    {
        foreach (var host in new[] { "mobi.kuwo.cn", "nmobi.kuwo.cn" })
        foreach (var br in new[] { "320kmp3", "192kmp3", "128kmp3" })
        {
            try
            {
                var url = $"http://{host}/mobi.s?type=convert_url_with_sign" +
                          "&source=kwplayer_ar_4.4.2.7_B_nuoweida_vh.apk&user=0" +
                          $"&br={br}&format=mp3&rid={rid}";
                var text = await Get(url);
                using var doc = JsonDocument.Parse(text);
                var u = S(doc.RootElement, "url");
                if (u.StartsWith("http")) return u;
                if (doc.RootElement.TryGetProperty("data", out var d))
                {
                    u = S(d, "url");
                    if (u.StartsWith("http")) return u;
                }
            }
            catch { }
        }
        return null;
    }

    public static async Task<List<Song>> KuwoHot()
    {
        try
        {
            var text = await Get("http://wapi.kuwo.cn/api/www/bang/bang/musicList?bangId=16&pn=1&rn=30");
            using var doc = JsonDocument.Parse(text);
            var list = new List<Song>();
            if (doc.RootElement.TryGetProperty("data", out var data) &&
                data.TryGetProperty("musicList", out var arr))
                foreach (var it in arr.EnumerateArray())
                {
                    var pic = S(it, "pic");
                    list.Add(new Song
                    {
                        Id = S(it, "musicrid").Replace("MUSIC_","") is var mid && mid.Length>0 ? mid : S(it, "rid"), Title = Clean(S(it, "name")),
                        Artist = Clean(S(it, "artist")), Album = Clean(S(it, "album")),
                        DurationSec = I(it, "duration"), Source = "kuwo", Cover = pic,
                    });
                }
            return list.Where(s => s.Title.Length > 0).ToList();
        }
        catch { return new(); }
    }

    public sealed record RecommendPlaylist(string Id, string Name, string Cover, string Desc);
    public static async Task<List<RecommendPlaylist>> KuwoRecommend()
    {
        try
        {
            var text = await Get("http://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList?loginUid=0&loginSid=0&appUid=76039576&pn=1&rn=24&order=hot");
            using var doc = JsonDocument.Parse(text);
            var list = new List<RecommendPlaylist>();
            if (doc.RootElement.TryGetProperty("data", out var data) &&
                data.TryGetProperty("data", out var arr))
                foreach (var it in arr.EnumerateArray())
                    list.Add(new RecommendPlaylist(S(it, "id"), Clean(S(it, "name")),
                        S(it, "img"), Clean(S(it, "desc"))));
            return list.Where(p => p.Name.Length > 0).ToList();
        }
        catch { return new(); }
    }

    public static async Task<List<Song>> KuwoPlaylistSongs(string pid)
    {
        try
        {
            var text = await Get($"http://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid={pid}&pn=0&rn=100&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=MUSIC_9.0.5.0_W1&newver=1");
            using var doc = JsonDocument.Parse(text);
            var list = new List<Song>();
            if (doc.RootElement.TryGetProperty("musiclist", out var arr))
                foreach (var it in arr.EnumerateArray())
                {
                    var pic = S(it, "web_albumpic_short").Trim();
                    list.Add(new Song
                    {
                        Id = S(it, "id"), Title = Clean(S(it, "name")),
                        Artist = Clean(S(it, "artist")), Album = Clean(S(it, "album")),
                        DurationSec = I(it, "duration"), Source = "kuwo",
                        Cover = !string.IsNullOrEmpty(S(it, "albumpic")) ? S(it, "albumpic") : string.IsNullOrEmpty(pic) ? S(it, "pic") : "https://img1.kuwo.cn/star/albumcover/" + pic,
                    });
                }
            return list.Where(s => s.Title.Length > 0 && s.Id.Length > 0).ToList();
        }
        catch { return new(); }
    }

    // ---------- 酷狗 ----------
    public static async Task<List<Song>> KugouSearch(string keyword, int limit = 30)
    {
        var url = "http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword=" +
                  Uri.EscapeDataString(keyword) + $"&page=1&pagesize={limit}";
        var text = await Get(url);
        using var doc = JsonDocument.Parse(text);
        var list = new List<Song>();
        if (doc.RootElement.TryGetProperty("data", out var data) &&
            data.TryGetProperty("info", out var arr))
            foreach (var it in arr.EnumerateArray())
                list.Add(new Song
                {
                    Id = S(it, "hash"), Hash = S(it, "hash"),
                    Title = Clean(S(it, "songname")), Artist = Clean(S(it, "singername")),
                    Album = Clean(S(it, "album_name")), DurationSec = I(it, "duration"),
                    Source = "kugou",
                    Cover = S(it, "imgurl").Replace("{size}", "240"),
                });
        return list.Where(s => s.Title.Length > 0 && s.Hash.Length > 0).ToList();
    }

    private static string Md5(string s) =>
        Convert.ToHexString(MD5.HashData(Encoding.UTF8.GetBytes(s))).ToLowerInvariant();

    public static async Task<string?> KugouPlayUrl(string hash)
    {
        // 旧 trackercdn 已失效时走 m.kugou.com playInfo 兜底（免费完整上限128k，付费拒绝）
        try
        {
            var text = await Get($"https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash={hash}");
            using var doc = JsonDocument.Parse(text);
            var r = doc.RootElement;
            var u = S(r, "url");
            var err = I(r, "errcode");
            if (u.StartsWith("http") && err == 0) return u;
        }
        catch { }
        try
        {
            var key = Md5(hash + "kgcloudv2");
            var text = await Get($"http://trackercdn.kugou.com/i/v2/?key={key}&hash={hash}&br=128&appid=1005&pid=2&cmd=25&behavior=play");
            using var doc = JsonDocument.Parse(text);
            var r = doc.RootElement;
            if (I(r, "status") == 1 && r.TryGetProperty("url", out var arr) && arr.GetArrayLength() > 0)
            {
                var u = arr[0].GetString() ?? "";
                if (u.StartsWith("http")) return u;
            }
        }
        catch { }
        return null;
    }

    public static async Task<string?> KugouLyric(Song song)
    {
        try
        {
            var kw = Uri.EscapeDataString($"{song.Artist} - {song.Title}");
            var durMs = Math.Max(0, song.DurationSec) * 1000;
            var text = await Get($"https://lyrics.kugou.com/search?ver=1&man=yes&client=mobi&keyword={kw}&duration={durMs}&hash={song.Hash}", timeoutSec: 8);
            using var doc = JsonDocument.Parse(text);
            if (!doc.RootElement.TryGetProperty("candidates", out var arr) || arr.GetArrayLength() == 0)
                return null;
            var c = arr[0];
            foreach (var cand in arr.EnumerateArray())
            {
                var d = Server.GetLong(cand, "duration");
                if (d > 10000) d /= 1000;
                if (song.DurationSec <= 0 || d <= 0 || Math.Abs(d - song.DurationSec) <= 15)
                { c = cand; break; }
            }
            var id = S(c, "id"); var key = S(c, "accesskey");
            var text2 = await Get($"https://lyrics.kugou.com/download?ver=1&client=pc&id={id}&accesskey={key}&fmt=lrc&charset=utf8", timeoutSec: 8);
            using var doc2 = JsonDocument.Parse(text2);
            var content = S(doc2.RootElement, "content");
            if (string.IsNullOrEmpty(content)) return null;
            return Encoding.UTF8.GetString(Convert.FromBase64String(content));
        }
        catch { return null; }
    }

    // ---------- 网易 ----------
    private const string NeteaseReferer = "https://music.163.com/";
    public static async Task<List<Song>> NeteaseSearch(string keyword, int limit = 30)
    {
        var url = "http://music.163.com/api/search/get?s=" + Uri.EscapeDataString(keyword) +
                  $"&type=1&offset=0&limit={limit}";
        var text = await Get(url, NeteaseReferer, "appver=2.0.2");
        using var doc = JsonDocument.Parse(text);
        var list = new List<Song>();
        if (doc.RootElement.TryGetProperty("result", out var result) &&
            result.TryGetProperty("songs", out var arr))
            foreach (var it in arr.EnumerateArray())
            {
                var artists = new List<string>();
                if (it.TryGetProperty("artists", out var ars))
                    foreach (var a in ars.EnumerateArray()) artists.Add(S(a, "name"));
                var album = "";
                var cover = "";
                if (it.TryGetProperty("album", out var al))
                {
                    album = S(al, "name");
                    cover = S(al, "picUrl");
                }
                list.Add(new Song
                {
                    Id = Server.GetLong(it, "id").ToString(), Title = Clean(S(it, "name")),
                    Artist = string.Join(" / ", artists), Album = Clean(album),
                    DurationSec = (int)(Server.GetLong(it, "duration") / 1000),
                    Source = "netease", Cover = cover,
                });
            }
        return list.Where(s => s.Title.Length > 0 && s.Id != "0").ToList();
    }

    public static string NeteasePlayUrl(string id) =>
        $"http://music.163.com/song/media/outer/url?id={id}.mp3";

    public static async Task<string?> NeteaseLyric(string id)
    {
        try
        {
            var text = await Get($"http://music.163.com/api/song/lyric?id={id}&lv=-1&kv=-1&tv=-1",
                NeteaseReferer, "appver=2.0.2", timeoutSec: 8);
            using var doc = JsonDocument.Parse(text);
            if (doc.RootElement.TryGetProperty("lrc", out var lrc))
            {
                var lyric = S(lrc, "lyric");
                if (!string.IsNullOrWhiteSpace(lyric)) return lyric;
            }
        }
        catch { }
        return null;
    }

    public static async Task<string?> KuwoLyric(string rid)
    {
        try
        {
            var text = await Get($"https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId={rid}", "https://www.kuwo.cn/", "kw_token=TEST", timeoutSec: 8);
            using var doc = JsonDocument.Parse(text);
            if (doc.RootElement.TryGetProperty("data", out var data) &&
                data.TryGetProperty("lrclist", out var arr))
            {
                var sb = new StringBuilder();
                foreach (var it in arr.EnumerateArray())
                {
                    if (!double.TryParse(S(it, "time"), out var t)) continue;
                    var m = (int)(t / 60); var sec = t - m * 60;
                    sb.AppendLine($"[{m:00}:{sec:00.00}]{S(it, "lineLyric")}");
                }
                if (sb.Length > 0) return sb.ToString();
            }
        }
        catch { }
        return null;
    }

    // ---------- 聚合 ----------
    public static async Task<List<Song>> SearchAll(string keyword) =>
        (await SearchAllChecked(keyword)).results;

    /// anyOk=false 表示三源全部请求失败（断联/音源全挂），与"搜不到"严格区分。
    public static async Task<(List<Song> results, bool anyOk)> SearchAllChecked(string keyword)
    {
        var tasks = new[]
        {
            SafeChecked(() => KuwoSearch(keyword)),
            SafeChecked(() => KugouSearch(keyword)),
            SafeChecked(() => NeteaseSearch(keyword)),
        };
        var checked_ = await Task.WhenAll(tasks);
        var results = checked_.Select(x => x.list).ToArray();
        var anyOk = checked_.Any(x => x.ok);
        // 三源全挂 = 断联，统一置断联状态（横幅+提示），不误报搜不到
        if (!anyOk) NetWatch.SetOffline();
        var merged = new List<Song>();
        var seen = new HashSet<string>();
        // 交错合并，三源都有露出；同歌名+歌手去重保留先到（酷我优先）
        for (var i = 0; i < 30; i++)
            foreach (var r in results)
            {
                if (i >= r.Count) continue;
                var s = r[i];
                var k = Match.Normalize(s.Title) + "|" + Match.Normalize(s.Artist);
                if (seen.Add(k)) merged.Add(s);
            }
        return (merged, anyOk);
    }

    private static async Task<List<Song>> Safe(Func<Task<List<Song>>> f)
    {
        try { return await f(); } catch { return new(); }
    }
    private static async Task<(List<Song> list, bool ok)> SafeChecked(Func<Task<List<Song>>> f)
    {
        try { return (await f(), true); } catch { return (new(), false); }
    }

    /// 解析完整版原唱播放地址：本源优先，失败跨源精确匹配；无完整版返回 null（不放试听）。
    public static async Task<string?> ResolvePlayUrl(Song song) =>
        (await ResolvePlayUrlChecked(song)).url;

    /// networkFailed=true 表示解析期间断联/三源全挂，不能误报"没有完整版"。
    public static async Task<(string? url, bool networkFailed)> ResolvePlayUrlChecked(Song song)
    {
        var direct = Match.HasVariant(song.Title) ? null : await PlayUrlOf(song);
        if (!string.IsNullOrEmpty(direct) && await ProbeAudio(direct, song.DurationSec))
            return (direct, false);
        var kw = $"{song.Title} {song.Artist}";
        var (found, anyOk) = await SearchAllChecked(kw);
        var cands = found.Where(c => !Match.HasVariant(c.Title) && Match.IsExactOriginal(song, c)
            && !(c.Source == song.Source && c.Id == song.Id)).Take(6).ToList();
        var tasks = cands.Select(async c =>
        {
            var u = await PlayUrlOf(c);
            return !string.IsNullOrEmpty(u) && await ProbeAudio(u, song.DurationSec) ? (c, u) : (null, null);
        }).ToList();
        while (tasks.Count > 0)
        {
            var done = await Task.WhenAny(tasks); tasks.Remove(done);
            var (c, u) = await done;
            if (u != null) { if (string.IsNullOrEmpty(song.Cover)) song.Cover = c!.Cover; return (u, false); }
        }
        return (null, !anyOk || NetWatch.IsOffline);
    }

    public static async Task<string?> PlayUrlOf(Song s) => s.Source switch
    {
        "kuwo" => await KuwoPlayUrl(s.Id),
        "kugou" => await KugouPlayUrl(s.Hash.Length > 0 ? s.Hash : s.Id),
        "netease" => NeteasePlayUrl(s.Id),
        _ => string.IsNullOrEmpty(s.Url) ? null : s.Url,
    };

    /// 探测真音频：Range 请求验 Content-Type 与总长，试听片段（明显短于全长）拒绝。
    public static async Task<bool> ProbeAudio(string url, int durationSec)
    {
        try
        {
            using var req = new HttpRequestMessage(HttpMethod.Get, url);
            req.Headers.Range = new System.Net.Http.Headers.RangeHeaderValue(0, 1023);
            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(6));
            using var resp = await Http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, cts.Token);
            if ((int)resp.StatusCode >= 400) return false;
            var ct = resp.Content.Headers.ContentType?.MediaType ?? "";
            if (ct.Contains("text") || ct.Contains("json") || ct.Contains("html")) return false;
            var total = resp.Content.Headers.ContentRange?.Length ?? resp.Content.Headers.ContentLength;
            if (durationSec <= 0 && total is > 0 && total < 1500000) return false;
            if (durationSec > 60 && total is > 0)
            {
                // 128kbps 全长约 duration*16KB；小于 35% 视为试听片段
                var expect = (long)durationSec * 16000;
                if (total < expect * 0.35) return false;
            }
            return true;
        }
        catch { return false; }
    }

    /// 歌词多源投票（照手机版 kllyrics）：三源各自搜索（不走 SearchAll 去重，
    /// 否则跨源同名候选被吃掉只剩本源），每源取最接近时长的候选并行取词，
    /// 按行文本共识投票优选（只优选不淘汰），无结果再放宽第二轮。
    public static async Task<List<LyricLine>> FetchLyrics(Song song)
    {
        var lines = await FetchLyricsRound(song, loose: false);
        if (lines.Count > 0) return lines;
        return await FetchLyricsRound(song, loose: true);
    }

    private static async Task<List<LyricLine>> FetchLyricsRound(Song song, bool loose)
    {
        var keyword = loose ? song.Title : $"{song.Title} {song.Artist}";
        var searches = await Task.WhenAll(
            Safe(() => KuwoSearch(keyword, 20)),
            Safe(() => KugouSearch(keyword, 20)),
            Safe(() => NeteaseSearch(keyword, 20)));
        var cands = new List<Song> { song };
        foreach (var list in searches)
        {
            var ok = list
                .Where(c => (loose ? Match.LyricAcceptableLoose(song, c)
                                   : Match.LyricAcceptable(song, c))
                    && !(c.Source == song.Source && c.Id == song.Id))
                .OrderBy(c => song.DurationSec > 0 && c.DurationSec > 0
                    ? Math.Abs(c.DurationSec - song.DurationSec) : 999)
                .Take(2);
            cands.AddRange(ok);
        }
        // 去重同源同 id；酷狗另加一条按歌名歌手直查歌词的投票者
        cands = cands.GroupBy(c => c.Source + ":" + c.Id).Select(g => g.First()).ToList();
        var tasks = cands.Select(async c => (src: c.Source, lines: ParseLrc(await LyricOf(c) ?? ""))).ToList();
        if (!cands.Any(c => c.Source == "kugou"))
            tasks.Add(Task.Run(async () => (src: "kugou", lines: ParseLrc(await KugouLyric(song) ?? ""))));
        var results = new List<(string src, List<LyricLine> lines)>();
        var deadline = Task.Delay(TimeSpan.FromSeconds(12));
        while (tasks.Count > 0)
        {
            var done = await Task.WhenAny(tasks.Cast<Task>().Append(deadline));
            if (done == deadline) break;
            var t = (Task<(string src, List<LyricLine> lines)>)done;
            tasks.Remove(t);
            try { var r = await t; if (r.lines.Count > 0) results.Add(r); } catch { }
            // 三源都有结果即可投票，不必等慢源
            if (results.Select(r => r.src).Distinct().Count() >= 3) break;
        }
        if (results.Count == 0) return new();
        return VoteLyrics(song, results);
    }

    private static List<LyricLine> VoteLyrics(Song song,
        List<(string src, List<LyricLine> lines)> results)
    {
        // 共识投票：与其它源共享的行越多分越高；行数与时长覆盖作辅助
        var sets = results.Select(r => r.lines
            .Select(l => Match.Normalize(l.Text)).Where(x => x.Length > 0).ToHashSet()).ToList();
        var best = results[0]; var bestScore = double.MinValue;
        for (var i = 0; i < results.Count; i++)
        {
            var shared = 0;
            for (var j = 0; j < results.Count; j++)
                if (j != i) shared += sets[i].Count(x => sets[j].Contains(x));
            var lines = results[i].lines;
            var cover = song.DurationSec > 0 && lines.Count > 0
                ? Math.Min(1.0, lines[^1].Time / song.DurationSec) : 0.5;
            var score = shared * 2.0 + Math.Min(lines.Count, 80) + cover * 20
                + (results[i].src == song.Source ? 3 : 0);
            if (score > bestScore) { bestScore = score; best = results[i]; }
        }
        return best.lines;
    }

    private static async Task<string?> LyricOf(Song s)
    {
        try
        {
            return s.Source switch
            {
                "kugou" => await KugouLyric(s),
                "netease" => await NeteaseLyric(s.Id),
                "kuwo" => await KuwoLyric(s.Id.Replace("MUSIC_", "")),
                _ => null,
            };
        }
        catch { return null; }
    }

    public static List<LyricLine> ParseLrc(string lrc)
    {
        var lines = new List<LyricLine>();
        var offsetMs = 0.0;
        var om = Regex.Match(lrc, @"\[offset:(-?\d+)\]");
        if (om.Success) offsetMs = double.Parse(om.Groups[1].Value) / 1000.0;
        var rx = new Regex(@"\[(\d+):(\d+(?:\.\d+)?)\]");
        foreach (var raw in lrc.Split('\n'))
        {
            var matches = rx.Matches(raw);
            if (matches.Count == 0) continue;
            var text = Regex.Replace(rx.Replace(raw, ""), @"<\d+:\d+(?:\.\d+)?>", "").Trim();
            if (text.Length == 0) continue;
            if (Regex.IsMatch(text, "^(作词|作曲|编曲|制作人|混音|录音|母带|出品|发行)")) continue;
            foreach (System.Text.RegularExpressions.Match m in matches)
            {
                var t = int.Parse(m.Groups[1].Value) * 60 + double.Parse(m.Groups[2].Value);
                lines.Add(new LyricLine { Time = Math.Max(0, t + offsetMs), Text = text });
            }
        }
        return lines.OrderBy(l => l.Time).ToList();
    }
}
