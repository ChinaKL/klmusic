using LibVLCSharp.Shared;

namespace KLMusic.Desktop;

public sealed class Player : IDisposable
{
    private LibVLC? _vlc;
    private MediaPlayer? _mp;
    private DateTime _playStartedAt = DateTime.MinValue;
    private volatile bool _intentionalStop;
    public event Action? Ended;
    public event Action<string>? Error;

    public void Init()
    {
        if (_mp != null) return;
        Core.Initialize();
        // 低性能：小缓存、关视频、软件解码音频足够
#if WINLATOR
        // Wine 下默认音频输出常无声，waveout 是 Wine 支持最稳的路径
        // --no-config: 不读/写 %APPDATA%\vlc\vlcrc，进程被强杀时半截配置
        // 不会毒害下次启动
        _vlc = new LibVLC("--no-video", "--aout=waveout", "--avcodec-hw=none",
            "--no-config",
            "--network-caching=2000", "--file-caching=1000", "--quiet");
#else
        _vlc = new LibVLC("--no-video", "--network-caching=1500", "--file-caching=1000",
            "--quiet");
#endif
        _mp = new MediaPlayer(_vlc);
        _mp.EndReached += (_, _) =>
        {
            // 一直切歌根源：切歌时 Stop() 旧媒体也会触发 EndReached，
            // 被当成播完又切下一首，连环跳。主动 Stop/刚开播 2 秒内的
            // EndReached 一律不算播完。
            if (_intentionalStop) return;
            if ((DateTime.UtcNow - _playStartedAt).TotalSeconds < 2) return;
            Ended?.Invoke();
        };
        _mp.EncounteredError += (_, _) => Error?.Invoke("播放出错，可能是音源失效");
    }

    public bool IsPlaying => _mp?.IsPlaying ?? false;
    public double PositionSec => _mp == null ? 0 : _mp.Time / 1000.0;
    public double LengthSec => _mp == null ? 0 : _mp.Length / 1000.0;

    public void Play(string url)
    {
        Init();
        _intentionalStop = true;
        try { _mp!.Stop(); } catch { }
        using var media = new Media(_vlc!, new Uri(url));
        media.AddOption(":network-caching=1500");
        _playStartedAt = DateTime.UtcNow;
        _mp!.Play(media);
        _intentionalStop = false;
    }

    public void Pause() => _mp?.Pause();
    public void Resume() => _mp?.Play();
    public void Stop()
    {
        _intentionalStop = true;
        try { _mp?.Stop(); } catch { }
        _intentionalStop = false;
    }
    public void Seek(double sec)
    {
        if (_mp != null) _mp.Time = (long)(sec * 1000);
    }
    public void SetVolume(double v)
    {
        if (_mp != null) _mp.Volume = (int)Math.Clamp(v * 100, 0, 100);
    }

    public void Dispose()
    {
        _mp?.Dispose();
        _vlc?.Dispose();
    }
}

/// 中文逐字时间：按字权重平滑分配（汉字等宽、标点停顿、空格跳过），
/// 在 i5-2430M 上零模型开销、实时跟随；英文整行按词分配但只做行级对齐显示。
public static class WordTimer
{
    public static bool IsChinese(string text) =>
        text.Any(c => c >= '\u4e00' && c <= '\u9fff');

    /// 返回每个字符的 [start,end] 相对行内进度 0..1
    public static (double Start, double End)[] CharSpans(string text)
    {
        var weights = new double[text.Length];
        for (var i = 0; i < text.Length; i++)
        {
            var c = text[i];
            weights[i] = c switch
            {
                ' ' or '\t' => 0.0,
                '，' or ',' or '、' => 0.6,
                '。' or '.' or '！' or '!' or '？' or '?' => 1.0,
                '…' => 1.2,
                _ when c >= '\u4e00' && c <= '\u9fff' => 1.0,
                _ when char.IsLetterOrDigit(c) => 0.55,
                _ => 0.3,
            };
        }
        var total = weights.Sum();
        if (total <= 0) total = 1;
        var spans = new (double, double)[text.Length];
        var acc = 0.0;
        for (var i = 0; i < text.Length; i++)
        {
            var start = acc / total;
            acc += weights[i];
            spans[i] = (start, acc / total);
        }
        return spans;
    }

    /// 行内进度 0..1（带羽化：当前字内连续扫过）
    public static double LineProgress(double now, double lineStart, double lineEnd)
    {
        if (lineEnd <= lineStart) lineEnd = lineStart + 4;
        // 提前 80ms 起扫、尾部留 120ms 停顿，贴合演唱呼吸
        var span = Math.Min(12.0, lineEnd - lineStart);
        var p = (now - lineStart + 0.08) / Math.Max(0.5, span - 0.04);
        return Math.Clamp(p, 0, 1);
    }
}
