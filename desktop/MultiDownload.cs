using System.Diagnostics;
using System.Net;
using System.Net.Http.Headers;
using System.Text.Json;

namespace KLMusic.Desktop;

// 软件内多线程分片下载：并行测速选线（512KB Range，不调用下载器）+ 负载扣分 + 12并发512KB分片
public static class MultiDownload
{
    private static readonly string[] Mirrors =
    {
        "https://klmusic.example.com",
        "https://mirror1.example.com",
        "https://mirror3.example.com",
        "https://mirror4.example.com",
        "https://mirror2.example.com",
        "https://mirror5.example.com",
        // Silly 明文 HTTP（无域名/HTTPS）：文件有 SHA-256 校验兜底，
        // 探活不过/大小不一致自动排除；只下公开安装包，不传任何密钥。
        "http://mirror6.example.com",
    };
    private static readonly HttpClient Http = Create();
    private static HttpClient Create()
    {
        var c = new HttpClient(new HttpClientHandler { AutomaticDecompression = DecompressionMethods.None })
        { Timeout = Timeout.InfiniteTimeSpan };
        c.DefaultRequestHeaders.UserAgent.ParseAdd($"KLMusic-Desktop/{Server.AppVersion} (Windows)");
        return c;
    }

    public static async Task DownloadAsync(string url, string dest, Action<string> progress)
    {
        var fileName = Path.GetFileName(new Uri(url).AbsolutePath);
        var candidates = new List<string>();
        foreach (var m in Mirrors) candidates.Add($"{m}/apk/{fileName}");
        // GitHub Release 镜像线：gh-proxy（默认镜像）+ ghfast（备用）+ GitCode（国内镜像）
        // + GitHub 原版 + 清华 TUNA。探活不过/大小不一致自动排除，不通不影响其他线。
        candidates.Add($"https://gh-proxy.com/https://github.com/ChinaKL/klmusic/releases/latest/download/{fileName}");
        candidates.Add($"https://ghfast.top/https://github.com/ChinaKL/klmusic/releases/latest/download/{fileName}");
        // GitCode 按 tag 下载，tag 两种写法都试（整包文件名尾部带版本号才拼）
        var vm = System.Text.RegularExpressions.Regex.Match(fileName, @"-(\d+\.\d+\.\d+)\.zip$");
        if (vm.Success)
        {
            candidates.Add($"https://gitcode.com/ChinaKL/klmusic/releases/download/v{vm.Groups[1].Value}/{fileName}");
            candidates.Add($"https://gitcode.com/ChinaKL/klmusic/releases/download/{vm.Groups[1].Value}/{fileName}");
        }
        candidates.Add($"https://github.com/ChinaKL/klmusic/releases/latest/download/{fileName}");
        candidates.Add($"https://mirrors.tuna.tsinghua.edu.cn/github-release/ChinaKL/klmusic/{fileName}");
        if (!candidates.Contains(url)) candidates.Insert(0, url);

        // 测速选线
        progress("正在自动测速选线…");
        var scoredBag = new System.Collections.Concurrent.ConcurrentBag<(string url, double score, double mbps, long total)>();
        await Task.WhenAll(candidates.Select(async c =>
        {
            try
            {
                var (mbps, total) = await Probe(c);
                if (total <= 0) return;
                double cpu = await LoadCpu(c);
                if (cpu >= 95) return;
                double score = mbps * (cpu < 0 ? 1 : Math.Max(0.2, 1 - cpu / 200));
                scoredBag.Add((c, score, mbps, total));
            }
            catch { }
        }));
        var scored = scoredBag.ToList();
        if (scored.Count == 0) throw new Exception("所有镜像测速失败，可重试断点续传");
        scored.Sort((a, b) => b.score.CompareTo(a.score));
        long totalSize = scored[0].total;
        // 只保留大小一致的镜像（旧版/错误文件排除），全部并行分片真分流
        var lines = scored.Where(x => x.total == totalSize).ToList();
        progress($"多镜像并行：{lines.Count} 条线路（最快 {lines[0].mbps * 1024:F0} KB/s），分片下载中…");

        // 断点续传：分片直接落盘 .part + .klstate 记录已完成分片，
        // 中断/失败/关软件后重下只补缺片，不从头来。
        const int chunk = 512 * 1024;
        int chunks = (int)((totalSize + chunk - 1) / chunk);
        var partPath = dest + ".part";
        var statePath = dest + ".klstate";
        var doneSet = new System.Collections.Concurrent.ConcurrentDictionary<int, byte>();
        long resumedBytes = 0;
        try
        {
            if (File.Exists(partPath) && new FileInfo(partPath).Length == totalSize &&
                File.Exists(statePath))
            {
                using var doc = JsonDocument.Parse(await File.ReadAllTextAsync(statePath));
                var r = doc.RootElement;
                if (r.GetProperty("file").GetString() == fileName &&
                    r.GetProperty("total").GetInt64() == totalSize &&
                    r.GetProperty("chunk").GetInt32() == chunk)
                {
                    foreach (var e in r.GetProperty("done").EnumerateArray())
                    {
                        int i = e.GetInt32();
                        if (i >= 0 && i < chunks && doneSet.TryAdd(i, 1))
                            resumedBytes += Math.Min(chunk, totalSize - (long)i * chunk);
                    }
                }
            }
        }
        catch { doneSet.Clear(); resumedBytes = 0; }
        if (resumedBytes > 0)
            progress($"断点续传：已下 {resumedBytes * 100 / totalSize}%，只补剩余部分…");
        else
        {
            using var fs0 = new FileStream(partPath, FileMode.Create, FileAccess.Write, FileShare.ReadWrite);
            fs0.SetLength(totalSize);
        }
        var stateLock = new object();
        void SaveState()
        {
            lock (stateLock)
            {
                try
                {
                    var json = JsonSerializer.Serialize(new
                    { file = fileName, total = totalSize, chunk, done = doneSet.Keys.OrderBy(x => x).ToArray() });
                    File.WriteAllText(statePath + ".tmp", json);
                    File.Move(statePath + ".tmp", statePath, true);
                }
                catch { }
            }
        }
        var pending = new System.Collections.Concurrent.ConcurrentQueue<int>(
            Enumerable.Range(0, chunks).Where(i => !doneSet.ContainsKey(i)));
        long doneBytes = resumedBytes;
        var sw = Stopwatch.StartNew();
        var workers = new List<Task>();
        var deadUntil = new System.Collections.Concurrent.ConcurrentDictionary<string, DateTime>();
        int workerSeq = -1;
        for (int li = 0; li < lines.Count; li++)
        for (int w = 0; w < 4; w++) // 每镜像4并发，12线拉满；服务器单IP限4、同时更新用户限8，超限429自动切线
        {
            int homeLine = li;
            workers.Add(Task.Run(async () =>
            {
                int seq = Interlocked.Increment(ref workerSeq);
                while (pending.TryDequeue(out int i))
                {
                    long start = (long)i * chunk;
                    long end = Math.Min(totalSize - 1, start + chunk - 1);
                    byte[]? data = null;
                    // 容错：本片依次试所有镜像，挂了的线冷却30秒自动跳过，
                    // 几条镜像挂了不断联；全挂则等一轮再试，最多约3分钟。
                    for (int round = 0; data == null; round++)
                    {
                        if (round >= 12) throw new Exception("所有镜像暂时不可用，已保留断点，可重试续传");
                        for (int k = 0; k < lines.Count && data == null; k++)
                        {
                            var line = lines[(homeLine + seq + k) % lines.Count];
                            if (deadUntil.TryGetValue(line.url, out var until) && DateTime.UtcNow < until)
                                continue;
                            try
                            {
                                using var req = new HttpRequestMessage(HttpMethod.Get, line.url);
                                req.Headers.Range = new RangeHeaderValue(start, end);
                                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(30));
                                using var resp = await Http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, cts.Token);
                                if (resp.StatusCode != HttpStatusCode.PartialContent)
                                    throw new Exception($"HTTP {(int)resp.StatusCode}");
                                var got = await resp.Content.ReadAsByteArrayAsync(cts.Token);
                                if (got.Length != end - start + 1)
                                    throw new Exception("分片长度不对");
                                data = got;
                            }
                            catch
                            {
                                deadUntil[line.url] = DateTime.UtcNow.AddSeconds(30);
                                progress($"一条镜像线路中断，自动切其他线路重试… {doneBytes * 100 / totalSize}%");
                            }
                        }
                        if (data == null) await Task.Delay(2000);
                    }
                        using (var fs = new FileStream(partPath, FileMode.Open, FileAccess.Write, FileShare.ReadWrite))
                        {
                            fs.Seek(start, SeekOrigin.Begin);
                            await fs.WriteAsync(data!);
                            await fs.FlushAsync();
                        }
                        doneSet[i] = 1;
                        SaveState();
                        long db = Interlocked.Add(ref doneBytes, data!.Length);
                        double kbps = (db - resumedBytes) / 1024.0 / Math.Max(0.1, sw.Elapsed.TotalSeconds);
                        progress($"多线程下载中 {db * 100 / totalSize}% · {kbps:F0} KB/s");
                }
            }));
        }
        await Task.WhenAll(workers); // 失败抛错，.part+.klstate 保留，下次续传
        if (doneSet.Count != chunks) throw new Exception("下载未完成，可重试续传");
        File.Move(partPath, dest, true);
        try { File.Delete(statePath); } catch { }
        progress("下载完成 100%，正在自动安装…");
    }

    private static async Task<(double mbps, long total)> Probe(string url)
    {
        using var req = new HttpRequestMessage(HttpMethod.Get, url);
        req.Headers.Range = new RangeHeaderValue(0, 512 * 1024 - 1); // 测速512KB
        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(4));
        var sw = Stopwatch.StartNew();
        using var resp = await Http.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, cts.Token);
        if (resp.StatusCode != HttpStatusCode.PartialContent) return (0, 0);
        long total = resp.Content.Headers.ContentRange?.Length ?? 0;
        await using var s = await resp.Content.ReadAsStreamAsync(cts.Token);
        var buf = new byte[65536]; long got = 0; int n;
        try { while ((n = await s.ReadAsync(buf, cts.Token)) > 0) got += n; } catch { }
        double sec = Math.Max(0.05, sw.Elapsed.TotalSeconds);
        return (got / 1048576.0 / sec, total);
    }

    private static async Task<double> LoadCpu(string fileUrl)
    {
        try
        {
            var origin = new Uri(fileUrl).GetLeftPart(UriPartial.Authority);
            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(3));
            var text = await Http.GetStringAsync(origin + "/load", cts.Token);
            using var doc = JsonDocument.Parse(text);
            if (doc.RootElement.TryGetProperty("cpuPercent", out var c)) return c.GetDouble();
            if (doc.RootElement.TryGetProperty("cpu", out var c2)) return c2.GetDouble();
        }
        catch { }
        return -1;
    }
}
