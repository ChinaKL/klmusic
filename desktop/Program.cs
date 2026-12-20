using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Controls.Presenters;
using Avalonia.Media;
using Avalonia.Styling;
using Avalonia.Themes.Fluent;

namespace KLMusic.Desktop;

public sealed class App : Application
{
    public override void Initialize()
    {
        Styles.Add(new FluentTheme());
        // 进度条：粗轨道 + 白色圆圈滑块（音量条已删，只剩进度条用 Slider）
        Styles.Add(new Style(x => x.OfType<Slider>().Template().OfType<Thumb>())
        {
            Setters =
            {
                new Setter(Thumb.WidthProperty, 20.0),
                new Setter(Thumb.HeightProperty, 20.0),
                new Setter(Thumb.CornerRadiusProperty, new CornerRadius(10)),
                new Setter(Thumb.BackgroundProperty, Brushes.White),
                new Setter(Thumb.BorderBrushProperty, new SolidColorBrush(Color.Parse("#2F7CF6"))),
                new Setter(Thumb.BorderThicknessProperty, new Thickness(2)),
            },
        });
        Styles.Add(new Style(x => x.OfType<Slider>().Template().OfType<Thumb>().Template().OfType<Border>())
        {
            Setters =
            {
                new Setter(Border.CornerRadiusProperty, new CornerRadius(10)),
                new Setter(Border.BackgroundProperty, Brushes.White),
                new Setter(Border.BorderBrushProperty, new SolidColorBrush(Color.Parse("#2F7CF6"))),
                new Setter(Border.BorderThicknessProperty, new Thickness(2)),
            },
        });
        // 粗轨道：已播蓝 / 未播浅灰，高 8
        Styles.Add(new Style(x => x.OfType<Slider>().Template().OfType<Avalonia.Controls.Primitives.Track>())
        {
            Setters = { new Setter(Avalonia.Controls.Primitives.Track.HeightProperty, 8.0) },
        });
        Styles.Add(new Style(x => x.OfType<Button>().Class("accentbtn").Template().OfType<ContentPresenter>())
        {
            Setters =
            {
                new Setter(ContentPresenter.BackgroundProperty, new SolidColorBrush(Color.Parse("#2F7CF6"))),
                new Setter(ContentPresenter.ForegroundProperty, Brushes.White),
            },
        });
        RequestedThemeVariant = Avalonia.Styling.ThemeVariant.Light; // 默认白色
    }

    public override void OnFrameworkInitializationCompleted()
    {
        if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
        {
            desktop.MainWindow = new MainWindow();
            desktop.ShutdownMode = ShutdownMode.OnMainWindowClose;
        }
        base.OnFrameworkInitializationCompleted();
    }
}

public static class Program
{
    public static bool BackgroundStart;
    public static System.Threading.EventWaitHandle? ShowEvent;
    [System.Runtime.InteropServices.DllImport("user32.dll", CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
    private static extern int MessageBoxW(IntPtr hWnd, string text, string caption, uint type);

    private static void LaunchLog(string msg)
    {
        try
        {
            File.AppendAllText(Path.Combine(AppContext.BaseDirectory, "klmusic-launch.log"),
                $"[{DateTime.Now:yyyy-MM-dd HH:mm:ss}] {msg}\n");
        }
        catch { }
    }

    [STAThread]
    public static void Main(string[] args)
    {
        LaunchLog("Main enter");
        BackgroundStart = args.Contains("--background");
        if (PatchUpdate.TryApplyUpdate(args)) return;
#if !WINLATOR
        if (OperatingSystem.IsWindows())
        {
        // 双进程修复：本地+全局双锁。旧版只占本地锁、不同会话/用户只认全局锁，
        // 任一已存在都算已在运行，唤醒已有窗口后退出，绝不开第二个进程/托盘图标。
        using var mutex = new System.Threading.Mutex(true, "KLMusicDesktopSingleInstance", out var createdNew);
        using var mutexGlobal = new System.Threading.Mutex(true, @"Global\KLMusicDesktopSingleInstance", out var createdGlobal);
        ShowEvent = new System.Threading.EventWaitHandle(false,
            System.Threading.EventResetMode.AutoReset, "KLMusicShowWindow");
        if (!createdNew || !createdGlobal)
        {
            try { ShowEvent.Set(); } catch { }
            try
            {
                using var ev = new System.Threading.EventWaitHandle(false,
                    System.Threading.EventResetMode.AutoReset, @"Global\KLMusicShowWindow");
                ev.Set();
            }
            catch { }
            LaunchLog("already running, signal show");
            return;
        }
        }
#endif
        // Winlator: 播放后 LibVLC 原生线程可能让旧进程关不掉，单实例锁会被
        // 残留进程一直占住，第二次启动静默退出。故 Winlator 版不设单实例锁，
        // 启动脚本会先 taskkill 残留进程。
        try
        {
#if WINLATOR
            // Winlator(Wine/Box64): 无 GPU 直通，强制软件渲染；内嵌中文字体兜底，
            // Wine 容器默认无中文字体，不嵌会全是方块
            AppBuilder.Configure<App>()
                .UsePlatformDetect()
                .With(new Avalonia.Win32PlatformOptions
                {
                    RenderingMode = new[] { Avalonia.Win32RenderingMode.Software },
                })
                .With(new FontManagerOptions
                {
                    FontFallbacks = new[]
                    {
                        new FontFallback
                        {
                            FontFamily = new FontFamily(
                                "avares://KLMusic/Assets/Fonts#Noto Sans CJK SC"),
                        },
                    },
                })
                .LogToTrace()
                .StartWithClassicDesktopLifetime(args);
#else
            AppBuilder.Configure<App>()
                .UsePlatformDetect()
                .LogToTrace()
                .StartWithClassicDesktopLifetime(args);
#endif
        }
        catch (Exception ex)
        {
            try
            {
                var dir = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "KLMusic");
                Directory.CreateDirectory(dir);
                File.AppendAllText(Path.Combine(dir, "crash.log"),
                    $"[{DateTime.Now:yyyy-MM-dd HH:mm:ss}] {ex}\n\n");
            }
            catch { }
            LaunchLog("CRASH: " + ex);
            try { MessageBoxW(IntPtr.Zero, "KL Music 启动失败，日志在程序目录 klmusic-launch.log\n\n" + ex.Message, "KL Music", 0x10); } catch { }
            throw;
        }
        // LibVLC 原生线程在 Wine/Box64 下可能阻止进程退出（关窗后残留，
        // 占锁/占音频，第二次打不开）。主窗口关闭后强制结束进程。
        LaunchLog("Main exit, force terminate");
        Environment.Exit(0);
    }
}
