using System.Collections.ObjectModel;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Threading;

namespace KLMusic.Desktop;

public sealed class MainWindow : Window
{
    private readonly Player _player = new();
    private readonly Grid _root = new();
    private readonly StackPanel _toasts = new()
    {
        Spacing = 8, HorizontalAlignment = HorizontalAlignment.Center,
        VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(0, 0, 0, 96),
    };
    // 断联提示横幅（标题栏下方，登录页/主界面共用）
    private readonly Border _netBanner = new() { IsVisible = false, Padding = new Thickness(16, 8) };
    private readonly TextBlock _netBannerText = new()
    {
        FontSize = 13, FontWeight = FontWeight.SemiBold,
        HorizontalAlignment = HorizontalAlignment.Center, TextWrapping = TextWrapping.Wrap,
    };
    private readonly DispatcherTimer _netTimer = new() { Interval = TimeSpan.FromSeconds(8) };
    private int _netTick;
    private bool _deviceRetryBusy;
    private Control? _authView;
    private Control? _mainView;
    private ContentControl _pageHost = new();
    private readonly Dictionary<string, Button> _navBtns = new();
    private string _page = "home";
    private readonly Dictionary<string, Vector> _pageScrollOffsets = new();
    private bool _entered;

    // 播放状态
    private List<Song> _queue = new();
    private int _queueIndex = -1;
    private Song? _current;
    private List<LyricLine> _lyrics = new();
    private bool _lyricsLoading;
    private bool _lyricsFailed;
    private int _lyricIndex = -1;
    private readonly DispatcherTimer _timer = new() { Interval = TimeSpan.FromMilliseconds(50) };
    private bool _seeking;

    // 数据
    private List<Playlist> _playlists = new();
    private List<Song> _searchResults = new();
    private List<Song> _hotSongs = new();
    private List<Sources.RecommendPlaylist> _recommend = new();
    private Playlist? _openPlaylist;

    // 播放条控件
    private TextBlock _nowTitle = T.Text_("未在播放", 15, T.Text, FontWeight.SemiBold);
    private TextBlock _nowArtist = T.Text_("选择一首歌开始", 12, T.Text2);
    private Border _nowCover = T.CoverPlaceholder(50);
    private Button _playBtn = T.IconBtn("▶", 48, 20, "播放/暂停");
    private Slider _progress = new() { Minimum = 0, Maximum = 1000, Value = 0 };
    private TextBlock _timeText = T.Text_("0:00", 12, T.Text2, mono: true);
    private TextBlock? _totalText;
    private TextBlock _lyricPreview = T.Text_("", 13, T.Accent2);
    private Button _favBtn = T.IconBtn("♡", 44, 18, "收藏");
    private Button _modeBtn = T.IconBtn("⇄", 40, 15, "播放模式");
    private ScreenLyricsWindow? _screenLyrics;
    private Border? _lyricHost;
    private DateTime _lastLyricPaint;
    private FullscreenLyricsWindow? _fullLyrics;

    private static readonly Dictionary<string, Bitmap> CoverCache = new();

    public MainWindow()
    {
        Title = "KL Music";
        try { Icon = T.AppWindowIcon(); } catch { }
        // 150% 缩放下有效空间约 1280x720，扣任务栏后工作区高约 672，
        // 默认窗口必须完整落在工作区内，播放条不能被任务栏遮住
#if WINLATOR
        // 手机横屏 Winlator 容器常见 1280x720，窗口留边距、触控可达
        Width = 1024; Height = 576;
        MinWidth = 800; MinHeight = 450;
#else
        Width = 1140; Height = 684;
        MinWidth = 920; MinHeight = 540;
#endif
        Background = T.B(T.Bg);
        FontFamily = T.Font;
        WindowStartupLocation = WindowStartupLocation.CenterScreen;
        // 去掉 Windows 原生上边框/标题栏，KLUI 自绘蓝渐变标题栏（保留系统缩放边）
        SystemDecorations = SystemDecorations.None;
        ExtendClientAreaToDecorationsHint = true;
        ExtendClientAreaChromeHints = Avalonia.Platform.ExtendClientAreaChromeHints.NoChrome;
        ExtendClientAreaTitleBarHeightHint = -1;
        _root.Children.Add(new Border { Background = T.B(T.Bg) });
        var shell = new DockPanel();
        var titleBar = BuildTitleBar();
        DockPanel.SetDock(titleBar, Dock.Top);
        shell.Children.Add(titleBar);
        _netBanner.Child = _netBannerText;
        DockPanel.SetDock(_netBanner, Dock.Top);
        shell.Children.Add(_netBanner);
        shell.Children.Add(_root);
        SetupNetWatch();
        Content = shell;
        _timer.Tick += (_, _) => OnTick();
        _player.Ended += () => Dispatcher.UIThread.Post(() => PlayNext(auto: true));
        _player.Error += msg => Dispatcher.UIThread.Post(() => Toast(msg, true));
        SetupTrayAndKeepAlive();
        Opened += async (_, _) => { ClampToWorkArea(); await Boot();
            if (Program.BackgroundStart) HideToTray();
            if (Environment.GetEnvironmentVariable("KL_TEST_MAIN") == "1")
            { Server.Username = "test"; EnterMain(); ShowPage("settings"); }
            if (Environment.GetEnvironmentVariable("KL_TEST_LYRICS") == "1")
            {
                Server.Username = "test"; EnterMain();
                _queue = new List<Song> { new Song { Id = "384997", Title = "爱情讯息", Artist = "郭静", DurationSec = 280, Source = "kuwo" } };
                _queueIndex = 0; _current = _queue[0];
                await LoadLyrics(_current);
                ShowPage("lyrics"); OpenFullscreenLyrics();
            }
            if (Environment.GetEnvironmentVariable("KL_TEST_OFFLINE") == "1")
            { Server.Username = "test"; EnterMain(); NetWatch.SetOffline(); }
            if (Environment.GetEnvironmentVariable("KL_TEST_FULLSCREEN") == "1")
            { await Task.Delay(800); OpenFullscreenLyrics(); }
            if (Environment.GetEnvironmentVariable("KL_TEST_FULLSCREEN_DEMO") == "1")
            {
                Server.Username = "test"; EnterMain();
                _current = new Song { Id = "demo", Title = "演示歌曲", Artist = "演示歌手", DurationSec = 240, Source = "kuwo" };
                _queue = new List<Song> { _current }; _queueIndex = 0;
                _lyrics = Enumerable.Range(1, 30).Select(i => new LyricLine
                { Time = (i - 16) * 5, Text = i == 16 ? "云会在花会开（当前行）" : $"第{i}行歌词演示文字" }).ToList();
                _lyricIndex = 15;
                await Task.Delay(500); OpenFullscreenLyrics();
            } };
        SizeChanged += (_, _) =>
        {
            if (_searchBox != null) _searchBox.Width = SearchBoxWidth();
            var cols = CardCols();
            if (_entered && cols != _cardCols && _page is "home" or "playlists")
            { _cardCols = cols; ShowPage(_page); }
        };
        Closing += (_, e) =>
        {
            // 点击关闭先二次确认：后台继续播放 / 完全退出 / 取消。
            // 更新重启走 Environment.Exit 不经这里；托盘「退出」已置 _allowClose。
            if (!_allowClose)
            {
                e.Cancel = true;
                if (!_confirmingClose) { _confirmingClose = true; ShowCloseConfirm(); }
                return;
            }
            DisposeTray();
            Store.Save();
#if WINLATOR
            // Wine 下同步 Dispose LibVLC 易挂死 UI 线程，窗口关不掉/进程残留。
            // 只后台 Stop，进程由 Program.Main 末尾 Environment.Exit 强制结束。
            System.Threading.Tasks.Task.Run(() => { try { _player.Stop(); } catch { } });
#else
            _player.Dispose();
#endif
        };
        KeyDown += (_, e) =>
        {
            if (e.Key == Key.Space && FocusManager?.GetFocusedElement() is not TextBox)
            { TogglePlay(); e.Handled = true; }
        };
    }


    // ===== 开机自启动 + 后台最低保活 =====
    private TrayIcon? _tray;
    private bool _allowClose;          // 已确认完全退出/更新重启时放行关闭
    private bool _confirmingClose;     // 关闭确认弹窗开着时防重复弹
    private DateTime? _bgIdleSince;    // 主程序关闭到后台后，无播放的起始时间
    private readonly DispatcherTimer _idleTimer = new() { Interval = TimeSpan.FromSeconds(5) };
    private void SetupTrayAndKeepAlive()
    {
        try
        {
            var menu = new NativeMenu();
            var open = new NativeMenuItem("打开 KL Music");
            open.Click += (_, _) => RestoreFromTray();
            var exit = new NativeMenuItem("退出");
            exit.Click += (_, _) => FullExit();
            menu.Items.Add(open); menu.Items.Add(exit);
            _tray = new TrayIcon
            {
                ToolTipText = "KL Music（后台保活中）",
                Menu = menu,
                IsVisible = true,
            };
            try { _tray.Icon = T.AppWindowIcon(); } catch { }
            _tray.Clicked += (_, _) => RestoreFromTray();
        }
        catch { }
        // 第二次双击图标时唤醒后台窗口
        System.Threading.Tasks.Task.Run(() =>
        {
            while (Program.ShowEvent != null)
            {
                try { Program.ShowEvent.WaitOne(); } catch { break; }
                Dispatcher.UIThread.Post(RestoreFromTray);
            }
        });
        _idleTimer.Tick += (_, _) => CheckBackgroundIdleExit();
        _idleTimer.Start();
        // 后台/最小化时定时器 50ms -> 1000ms，最低保活不耗性能；屏幕歌词开着保持流畅
        PropertyChanged += (_, e) =>
        {
            if (e.Property == WindowStateProperty || e.Property == IsVisibleProperty)
                UpdateTimerRate();
        };
    }

    private void UpdateTimerRate()
    {
        var background = !IsVisible || WindowState == WindowState.Minimized;
        _timer.Interval = TimeSpan.FromMilliseconds(
            background && _screenLyrics == null ? 1000 : 50);
    }

    private void HideToTray()
    {
        Hide();
        ShowInTaskbar = false;
        UpdateTimerRate();
    }

    // 托盘图标必须先隐藏再释放：更新重启 Environment.Exit 绕过 Closing 时
    // 不清理就会在任务栏留幽灵图标（更新几次留几个）。
    internal void DisposeTray()
    {
        try { if (_tray != null) { _tray.IsVisible = false; _tray.Dispose(); _tray = null; } } catch { }
    }

    private void FullExit()
    {
        _allowClose = true;
        DisposeTray();
        Close();
    }

    private void ShowCloseConfirm()
    {
        var win = new Window
        {
            Title = "关闭 KL Music", Width = 460, Height = 230,
            Background = T.B(T.Bg), FontFamily = T.Font,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            CanResize = false,
        };
        var stack = new StackPanel { Spacing = 14, Margin = new Thickness(26) };
        stack.Children.Add(T.Text_("关闭 KL Music？", 20, T.Text, FontWeight.Bold));
        var hint = T.Text_(_player.IsPlaying
            ? "后台继续播放：关到托盘接着播；播完或暂停满 1 分钟自动完全退出。"
            : "后台运行：关到托盘；1 分钟内没有播放将自动完全退出，不占性能。", 14, T.Text2);
        hint.TextWrapping = TextWrapping.Wrap;
        stack.Children.Add(hint);
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
        var bg = T.Btn("后台运行", primary: true, height: 44);
        bg.Click += (_, _) => { win.Close(); HideToTray(); };
        var quit = T.Btn("完全退出", height: 44);
        quit.Click += (_, _) => { win.Close(); FullExit(); };
        var cancel = T.Btn("取消", height: 44);
        cancel.Click += (_, _) => win.Close();
        row.Children.Add(bg); row.Children.Add(quit); row.Children.Add(cancel);
        stack.Children.Add(row);
        win.Content = stack;
        win.Closed += (_, _) => _confirmingClose = false;
        win.ShowDialog(this);
    }

    // 主程序关闭到后台后：正在播放就一直保活；连续 1 分钟没有播放
    // （暂停/播完/没播）自动完全退出并清托盘图标。
    private void CheckBackgroundIdleExit()
    {
        if (IsVisible || _allowClose || _updating) { _bgIdleSince = null; return; }
        if (_player.IsPlaying) { _bgIdleSince = null; return; }
        _bgIdleSince ??= DateTime.UtcNow;
        if ((DateTime.UtcNow - _bgIdleSince.Value).TotalSeconds >= 60)
            FullExit();
    }

    private void RestoreFromTray()
    {
        _bgIdleSince = null;
        ShowInTaskbar = true;
        Show();
        WindowState = WindowState.Normal;
        Activate();
        UpdateTimerRate();
    }

    internal static void ApplyAutoStart()
    {
#if !WINLATOR
        try
        {
            using var key = Microsoft.Win32.Registry.CurrentUser.OpenSubKey(
                @"Software\Microsoft\Windows\CurrentVersion\Run", writable: true);
            if (key == null) return;
            if (Store.Settings.AutoStart)
            {
                var exe = Environment.ProcessPath;
                if (!string.IsNullOrEmpty(exe))
                    key.SetValue("KLMusic", $"\"{exe}\" --background");
            }
            else key.DeleteValue("KLMusic", throwOnMissingValue: false);
        }
        catch { }
#endif
    }

    private int _cardCols;
    private TextBox? _searchBox;
    private double SearchBoxWidth()
    {
        var w = Bounds.Width > 0 ? Bounds.Width : Width;
        return Math.Clamp(w - 212 - 44 - 196 - 72, 200, 420);
    }

    private Button? _maxBtn;
    private Border BuildTitleBar()
    {
        var grad = new LinearGradientBrush
        {
            StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative),
            EndPoint = new RelativePoint(1, 0, RelativeUnit.Relative),
            GradientStops =
            {
                new GradientStop(Color.Parse("#2F7BFF"), 0),
                new GradientStop(Color.Parse("#19A7C2"), 1),
            },
        };
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("Auto,*,Auto,Auto,Auto") };
        var title = new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 10,
            Margin = new Thickness(16, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center,
            Children =
            {
                Centered(T.Text_("♪", 17, Colors.White, FontWeight.Bold)),
                Centered(T.Text_("KL Music", 15, Colors.White, FontWeight.Bold)),
                Centered(T.Text_("电脑版", 12, Color.Parse("#D6EBFF"))),
            },
        };
        Grid.SetColumn(title, 0); grid.Children.Add(title);
        static TextBlock Centered(TextBlock t)
        { t.VerticalAlignment = VerticalAlignment.Center; return t; }
        Button WinBtn(string glyph, string tip)
        {
            var b = new Button
            {
                // 方正等大：三键同宽同高同基线，字形单独居中不再歪斜
                Content = new TextBlock
                {
                    Text = glyph, FontSize = 13, FontFamily = T.Font,
                    Foreground = Brushes.White, TextAlignment = TextAlignment.Center,
                    VerticalAlignment = VerticalAlignment.Center,
                    HorizontalAlignment = HorizontalAlignment.Center,
                    LineHeight = 16,
                },
                Width = 46, Height = 44, Padding = new Thickness(0),
                Margin = new Thickness(0),
                Background = Brushes.Transparent, Foreground = Brushes.White,
                BorderThickness = new Thickness(0), CornerRadius = new CornerRadius(0),
                HorizontalContentAlignment = HorizontalAlignment.Center,
                VerticalContentAlignment = VerticalAlignment.Center,
            };
            ToolTip.SetTip(b, tip);
            b.PointerEntered += (_, _) => b.Background =
                new SolidColorBrush(Color.FromArgb(70, 255, 255, 255));
            b.PointerExited += (_, _) => b.Background = Brushes.Transparent;
            return b;
        }
        var min = WinBtn("—", "最小化");
        min.Click += (_, _) => WindowState = WindowState.Minimized;
        Grid.SetColumn(min, 2); grid.Children.Add(min);
        _maxBtn = WinBtn("▢", "最大化/还原");
        _maxBtn.Click += (_, _) => ToggleMaximize();
        Grid.SetColumn(_maxBtn, 3); grid.Children.Add(_maxBtn);
        var close = WinBtn("✕", "关闭");
        close.PointerEntered += (_, _) => close.Background = T.B(Color.Parse("#E5484D"));
        close.Click += (_, _) => Close();
        Grid.SetColumn(close, 4); grid.Children.Add(close);
        var bar = new Border { Background = grad, Height = 44, Child = grid };
        bar.PointerPressed += (_, e) =>
        {
            if (!e.GetCurrentPoint(bar).Properties.IsLeftButtonPressed) return;
            if (e.ClickCount == 2) ToggleMaximize();
            else BeginMoveDrag(e);
        };
        return bar;
    }

    private void ToggleMaximize()
    {
        WindowState = WindowState == WindowState.Maximized
            ? WindowState.Normal : WindowState.Maximized;
        if (_maxBtn != null)
            if (_maxBtn.Content is TextBlock mt) mt.Text = WindowState == WindowState.Maximized ? "▣" : "▢";
    }

    private void ClampToWorkArea()
    {
        try
        {
            var screen = Screens.ScreenFromWindow(this) ?? Screens.Primary;
            if (screen == null) return;
            var wa = screen.WorkingArea;
            var scale = screen.Scaling <= 0 ? 1 : screen.Scaling;
            var maxW = wa.Width / scale - 16;
            var maxH = wa.Height / scale - 16;
            if (Width > maxW) Width = Math.Max(MinWidth, maxW);
            if (Height > maxH) Height = Math.Max(MinHeight, maxH);
            Position = new PixelPoint(
                wa.X + Math.Max(0, (wa.Width - (int)(Width * scale)) / 2),
                wa.Y + Math.Max(0, (wa.Height - (int)(Height * scale)) / 2));
        }
        catch { }
    }

    private double ContentWidth()
    {
        var w = Bounds.Width > 0 ? Bounds.Width : Width;
        return Math.Max(560, w - 212 - 48);
    }
    private int CardCols()
    {
        var cw = ContentWidth();
        return cw >= 980 ? 5 : cw >= 720 ? 4 : 3;
    }
    private double CardCoverSize()
    {
        var cols = CardCols();
        return Math.Floor((ContentWidth() - (cols - 1) * 14) / cols) - 28;
    }

    // ================= 断联提示 =================
    // 统一检测（NetWatch）+ 顶部横幅：断联常驻提示，恢复提示并自动刷新。
    // 只做断联提示，不做离线模式。
    private void SetupNetWatch()
    {
        NetWatch.Changed += (online, wasOffline) =>
            Dispatcher.UIThread.Post(() => OnNetChanged(online, wasOffline));
        _netTimer.Tick += async (_, _) =>
        {
            // 断联时每 8 秒探活等恢复；在线时约 32 秒探一次防悄悄断联
            if (NetWatch.IsOffline || ++_netTick % 4 == 0)
                await NetWatch.Probe();
        };
        if (Environment.GetEnvironmentVariable("KL_TEST_OFFLINE") == "1") return; // 截图验证：不探活冲掉断联态
        _netTimer.Start();
        _ = NetWatch.Probe();
    }

    private void OnNetChanged(bool online, bool wasOffline)
    {
        if (!online)
        {
            _netBanner.Background = T.B(Color.Parse(T.Light ? "#FDE8E8" : "#3A1620"));
            _netBanner.BorderBrush = T.B(T.Danger);
            _netBanner.BorderThickness = new Thickness(0, 0, 0, 1);
            _netBannerText.Foreground = T.B(T.Danger);
            _netBannerText.Text = $"⚠ {NetWatch.OfflineText}，部分功能暂不可用，正在自动重试，恢复后自动刷新";
            _netBanner.IsVisible = true;
            return;
        }
        if (!wasOffline) { _netBanner.IsVisible = false; return; }
        // 恢复：绿横幅短暂提示 + 自动刷新首页/热搜/歌单
        _netBanner.Background = T.B(Color.Parse(T.Light ? "#E2F5E9" : "#123324"));
        _netBanner.BorderBrush = T.B(T.Ok);
        _netBanner.BorderThickness = new Thickness(0, 0, 0, 1);
        _netBannerText.Foreground = T.B(T.Ok);
        _netBannerText.Text = "✓ 网络已恢复，正在自动刷新";
        _netBanner.IsVisible = true;
        Toast("网络已恢复");
        _ = Task.Delay(3500).ContinueWith(_ => Dispatcher.UIThread.Post(() =>
        { if (!NetWatch.IsOffline) _netBanner.IsVisible = false; }));
        _hotKeywords = new(); // 热搜下次弹出重新拉
        if (_entered)
        {
            _ = LoadHome();
            _ = LoadPlaylists();
        }
        else _ = RetryDeviceLoginOnce();
    }

    private async Task RetryDeviceLoginOnce()
    {
        if (_deviceRetryBusy || _entered) return;
        _deviceRetryBusy = true;
        try
        {
            var st = (await DeviceAuth.RequestStatus()).Status;
            if (st == "approved" && await DeviceAuth.TryDeviceLogin())
                Dispatcher.UIThread.Post(EnterMain);
        }
        catch { }
        finally { _deviceRetryBusy = false; }
    }

    // ================= 启动 / 授权 =================
    private async Task Boot()
    {
        Store.Load();
        ApplyAutoStart();
        if (Environment.GetEnvironmentVariable("KL_TEST_LIGHT") == "1") Store.Settings.Theme = "light";
        T.Apply(Store.Settings.Theme == "light");
        Application.Current!.RequestedThemeVariant = Store.Settings.Theme == "light"
            ? Avalonia.Styling.ThemeVariant.Light : Avalonia.Styling.ThemeVariant.Dark;
        Background = T.B(T.Bg);
        if (Environment.GetEnvironmentVariable("KL_TEST_MAIN") == "1" ||
            Environment.GetEnvironmentVariable("KL_TEST_LYRICS") == "1") return;
        ShowSplash();
        try { DeviceAuth.Init(); } catch { }
#if WINLATOR
        // Winlator 不是机房授权设备：不做设备指纹申请（Wine 指纹各容器雷同会串），
        // 直接走账号登录/注册
        await Task.Delay(600);
        ShowAuth("winlator");
        _ = EventsLoop();
        return;
#else
        await Task.Delay(900);
        string status = "unknown";
        try { status = (await DeviceAuth.RequestStatus()).Status; }
        catch { /* 断联：走登录页，顶部横幅已提示，不误报等待放行 */ }
        if (status == "approved")
        {
            try
            {
                if (await DeviceAuth.TryDeviceLogin()) { EnterMain(); return; }
            }
            catch { }
            ShowAuth("pending");
            _ = PollDeviceStatus();
            _ = EventsLoop();
            return;
        }
        ShowAuth(status);
        _ = PollDeviceStatus();
        _ = EventsLoop();
#endif
    }

    private void ShowSplash()
    {
        var dots = new Canvas { Width = 56, Height = 56, HorizontalAlignment = HorizontalAlignment.Center };
        var dotBrush = T.B(T.Accent2);
        for (var i = 0; i < 8; i++)
        {
            var d = new Avalonia.Controls.Shapes.Ellipse
            { Width = 6, Height = 6, Fill = dotBrush, Opacity = 0.15 + i * 0.11 };
            var ang = i * Math.PI / 4;
            Canvas.SetLeft(d, 25 + 22 * Math.Cos(ang));
            Canvas.SetTop(d, 25 + 22 * Math.Sin(ang));
            dots.Children.Add(d);
        }
        var rotate = new Avalonia.Animation.Animation
        {
            Duration = TimeSpan.FromSeconds(1.6),
            IterationCount = Avalonia.Animation.IterationCount.Infinite,
            Children =
            {
                new Avalonia.Animation.KeyFrame
                {
                    Cue = new Avalonia.Animation.Cue(0),
                    Setters = { new Avalonia.Styling.Setter(RotateTransform.AngleProperty, 0.0) },
                },
                new Avalonia.Animation.KeyFrame
                {
                    Cue = new Avalonia.Animation.Cue(1),
                    Setters = { new Avalonia.Styling.Setter(RotateTransform.AngleProperty, 360.0) },
                },
            },
        };
        dots.RenderTransform = new RotateTransform();
        dots.RenderTransformOrigin = RelativePoint.Center;
        rotate.RunAsync(dots);

        var logo = new StackPanel { Spacing = 0, HorizontalAlignment = HorizontalAlignment.Center };
        var splashIcon = T.AppIcon(112);
        splashIcon.HorizontalAlignment = HorizontalAlignment.Center;
        logo.Children.Add(splashIcon);
        logo.Children.Add(new TextBlock
        {
            Text = "KL MUSIC", FontSize = 30, FontWeight = FontWeight.Bold, FontFamily = T.Font,
            Foreground = T.B(T.Text), HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(0, 18, 0, 0), LetterSpacing = 6,
        });
        logo.Children.Add(new TextBlock
        {
            Text = "来听点音乐放松吧", FontSize = 13, FontFamily = T.Font,
            Foreground = T.B(T.Text2), HorizontalAlignment = HorizontalAlignment.Center,
            Margin = new Thickness(0, 6, 0, 34),
        });
        logo.Children.Add(dots);
        SetRoot(new Border
        {
            Background = T.B(T.SplashBg),
            Child = new Grid { Children = { new Border { Child = logo, VerticalAlignment = VerticalAlignment.Center } } },
        });
    }

    private void SetRoot(Control c)
    {
        _root.Children.Clear();
        _root.Children.Add(c);
        _root.Children.Add(_toasts);
    }

    private string _lastDeviceStatus = "";
    private async Task PollDeviceStatus()
    {
        while (!_entered)
        {
            await Task.Delay(TimeSpan.FromSeconds(15));
            if (_entered) break;
            try
            {
                var st = (await DeviceAuth.RequestStatus()).Status;
                if (st == "approved" && await DeviceAuth.TryDeviceLogin())
                {
                    Dispatcher.UIThread.Post(EnterMain);
                    break;
                }
                if (st == "revoked" && _lastDeviceStatus != "revoked")
                {
                    _lastDeviceStatus = st;
                    Dispatcher.UIThread.Post(() => ShowAuth("revoked"));
                }
            }
            catch { }
        }
    }

    private void ShowAuth(string status)
    {
        var left = new StackPanel { Spacing = 0, VerticalAlignment = VerticalAlignment.Center };
        left.Children.Add(T.AppIcon(92));
        left.Children.Add(T.Text_("KL MUSIC", 34, T.Text, FontWeight.Bold));
        left.Children.Add(T.Text_("电脑版 · 方正硬朗，极致流畅", 14, T.Text2));

        var statusBox = new Border
        {
            Background = T.B(T.Panel), BorderBrush = T.B(T.Line), BorderThickness = new Thickness(1),
            Padding = new Thickness(16), Margin = new Thickness(0, 26, 0, 0),
        };
        var statusText = NetWatch.IsOffline
            ? $"{NetWatch.DisconnectHint}。恢复后会自动检测授权设备并刷新。"
            : status switch
        {
            "pending" => "这台设备已提交授权申请，等待管理员在后台放行。放行后将自动进入，无需登录。",
            "revoked" => "此设备授权已被收回，请注册账号并登录",
            "conflict" => "这台设备的密钥与登记不一致，请联系管理员在后台收回后重新申请，或直接登录账号。",
            "winlator" => "Winlator 专用版：请登录账号使用。听歌、歌单、歌词与电脑版一致。",
            _ => "这台设备未授权。可以注册并登录，或登录已有账号；机房授权设备放行后免登录。",
        };
        statusBox.Child = T.Text_(statusText, 14, status == "revoked" ? T.Danger : T.Text2);
        ((TextBlock)statusBox.Child).TextWrapping = TextWrapping.Wrap;
        left.Children.Add(statusBox);

        // 登录 / 注册表单
        var form = new StackPanel { Spacing = 12, Width = 360, VerticalAlignment = VerticalAlignment.Center };
        var tabRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 0 };
        var loginTab = T.Btn("登录", primary: true, height: 42);
        var regTab = T.Btn("注册并登录", height: 42);
        loginTab.Width = 180; regTab.Width = 180;
        tabRow.Children.Add(loginTab); tabRow.Children.Add(regTab);
        form.Children.Add(tabRow);

        var username = T.Input("账号（3-12 位英文和数字）");
        var password = T.Input("密码（至少 8 位）", password: true);
        var nickname = T.Input("昵称（默认设备名）");
        nickname.Text = Server.DeviceNickname;
        var email = T.Input("邮箱（知名邮箱）");
        var codeRow = new Grid { ColumnDefinitions = new ColumnDefinitions("*,110") };
        var code = T.Input("邮箱验证码");
        var sendCode = T.Btn("发送验证码", height: 42);
        Grid.SetColumn(code, 0); Grid.SetColumn(sendCode, 1);
        codeRow.Children.Add(code); codeRow.Children.Add(sendCode);
        var submit = T.Btn("登录", primary: true, height: 46);
        submit.HorizontalAlignment = HorizontalAlignment.Stretch;
        var hint = T.Text_("", 13, T.Danger);
        hint.TextWrapping = TextWrapping.Wrap;

        var regFields = new StackPanel { Spacing = 12 };
        regFields.Children.Add(nickname); regFields.Children.Add(email); regFields.Children.Add(codeRow);
        regFields.IsVisible = false;

        form.Children.Add(username);
        form.Children.Add(password);
        form.Children.Add(regFields);
        form.Children.Add(submit);
        form.Children.Add(hint);

        var isReg = false;
        void SetMode(bool reg)
        {
            isReg = reg;
            regFields.IsVisible = reg;
            submit.Content = reg ? "注册并登录" : "登录";
            T.SetPrimary(loginTab, !reg);
            T.SetPrimary(regTab, reg);
            hint.Text = "";
        }
        loginTab.Click += (_, _) => SetMode(false);
        regTab.Click += (_, _) => SetMode(true);
        if (status == "revoked") SetMode(true);

        sendCode.Click += async (_, _) =>
        {
            try
            {
                sendCode.IsEnabled = false;
                using var doc = await Server.Send(HttpMethod.Post, "/api/email/code",
                    new { email = email.Text?.Trim() ?? "", purpose = "register" }, auth: false);
                hint.Foreground = T.B(T.Ok); hint.Text = "验证码已经发送，请查收邮箱";
            }
            catch (Exception ex) { hint.Foreground = T.B(T.Danger); hint.Text = NetWatch.Friendly(ex, "发送验证码"); }
            finally { sendCode.IsEnabled = true; }
        };

        submit.Click += async (_, _) =>
        {
            try
            {
                submit.IsEnabled = false;
                hint.Text = "";
                var body = isReg
                    ? (object)new
                    {
                        username = username.Text?.Trim() ?? "", password = password.Text ?? "",
                        nickname = nickname.Text?.Trim() ?? "", email = email.Text?.Trim() ?? "",
                        code = code.Text?.Trim() ?? "", clientType = "desktop",
                    }
                    : new
                    {
                        username = username.Text?.Trim() ?? "", password = password.Text ?? "",
                        clientType = "desktop",
                    };
                using var doc = await Server.Send(HttpMethod.Post,
                    isReg ? "/api/register" : "/api/login", body, auth: false);
                Server.Token = Server.GetStr(doc.RootElement, "token");
                Server.RestrictedDevice = false;
                Server.DeveloperCredit = false;
                Server.ApplyUser(doc.RootElement);
                EnterMain();
            }
            catch (Exception ex) { hint.Foreground = T.B(T.Danger); hint.Text = NetWatch.Friendly(ex, isReg ? "注册" : "登录"); }
            finally { submit.IsEnabled = true; }
        };

        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,420") };
        var leftHost = new Border { Padding = new Thickness(64, 40), Child = left };
        var rightHost = new Border
        {
            Background = T.B(T.Panel), BorderBrush = T.B(T.LineSoft),
            BorderThickness = new Thickness(1, 0, 0, 0),
            Padding = new Thickness(30, 40), Child = form,
        };
        Grid.SetColumn(leftHost, 0); Grid.SetColumn(rightHost, 1);
        grid.Children.Add(leftHost); grid.Children.Add(rightHost);
        _authView = grid;
        SetRoot(grid);
    }

    // ================= 主界面 =================
    private void EnterMain()
    {
        if (_entered) return;
        _entered = true;
        BuildMain();
        _timer.Start();
        _ = LoadHome();
        _ = LoadPlaylists();
        if (Environment.GetEnvironmentVariable("KL_TEST_FULLSCREEN_DEMO") != "1") _ = CheckNoticeAndUpdate();
        _ = EventsLoop();
        if (Store.Settings.ScreenLyrics) ToggleScreenLyrics(true);
    }

    private void BuildMain()
    {
        _pageHost = new ContentControl();
        var shell = new Grid { RowDefinitions = new RowDefinitions("*,Auto") };
        var body = new Grid { ColumnDefinitions = new ColumnDefinitions("212,*") };

        // 左侧栏
        var rail = new Border
        {
            Background = T.B(T.Rail),
            BorderBrush = T.B(T.LineSoft), BorderThickness = new Thickness(0, 0, 1, 0),
        };
        var railStack = new StackPanel { Spacing = 0 };
        var brand = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10, Margin = new Thickness(18, 20, 18, 22) };
        brand.Children.Add(T.AppIcon(42));
        var brandText = new StackPanel { Spacing = 0, VerticalAlignment = VerticalAlignment.Center };
        brandText.Children.Add(T.Text_("KL MUSIC", 16, T.Text, FontWeight.Bold));
        brandText.Children.Add(T.Text_("电脑版", 11, T.Text3));
        brand.Children.Add(brandText);
        railStack.Children.Add(brand);

        foreach (var (key, label) in new[]
        {
            ("home", "首页"), ("search", "搜索"), ("playlists", "歌单"),
            ("favorites", "收藏"), ("settings", "设置"),
        })
        {
            var btn = NavButton(key, label);
            _navBtns[key] = btn;
            railStack.Children.Add(btn);
        }

        railStack.Children.Add(new Border { Height = 18 });
        railStack.Children.Add(T.HLine());
        var account = new StackPanel { Spacing = 6, Margin = new Thickness(18, 16) };
        if (Server.RestrictedDevice)
        {
            // 昵称 = 设备名，金标 + 设备信息，不显示管理员账号
            account.Children.Add(T.Text_(Server.DeviceNickname, 15, T.Text, FontWeight.SemiBold));
            account.Children.Add(GoldBadge());
            account.Children.Add(T.Text_(Server.DeviceInfo, 11, T.Text2));
        }
        else
        {
            var displayName = string.IsNullOrEmpty(Server.Nickname) ? Server.DeviceNickname : Server.Nickname;
            account.Children.Add(T.Text_(displayName, 15, T.Text, FontWeight.SemiBold));
            account.Children.Add(T.Text_($"账号 {Server.Username}", 12, T.Text2));
        }
        var railGrid = new Grid { RowDefinitions = new RowDefinitions("*,Auto") };
        var accountHost = new Border { Child = account };
        Grid.SetRow(accountHost, 1);
        var railScroll = new ScrollViewer { Content = railStack };
        Grid.SetRow(railScroll, 0);
        railGrid.Children.Add(railScroll);
        railGrid.Children.Add(accountHost);
        rail.Child = railGrid;
        Grid.SetColumn(rail, 0);
        body.Children.Add(rail);

        // 右侧：顶栏 + 页面
        var right = new Grid { RowDefinitions = new RowDefinitions("Auto,*") };
        var top = new Border
        {
            Background = T.B(T.Bg), BorderBrush = T.B(T.LineSoft),
            BorderThickness = new Thickness(0, 0, 0, 1), Padding = new Thickness(22, 14),
        };
        var topGrid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
        var searchBox = T.Input("搜索歌曲、歌手");
        _searchBox = searchBox;
        searchBox.Width = SearchBoxWidth();
        searchBox.KeyDown += async (_, e) =>
        {
            if (e.Key == Key.Enter) await DoSearch(searchBox.Text ?? "");
        };
        AttachSearchPopup(searchBox, async kw => await DoSearch(kw));
        var searchBtn = T.Btn("搜索", primary: true, height: 42);
        searchBtn.Click += async (_, _) => await DoSearch(searchBox.Text ?? "");
        var searchRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 0 };
        searchRow.Children.Add(searchBox); searchRow.Children.Add(searchBtn);
        Grid.SetColumn(searchRow, 0);
        topGrid.Children.Add(searchRow);
        top.Child = topGrid;
        Grid.SetRow(top, 0);
        right.Children.Add(top);
        Grid.SetRow(_pageHost, 1);
        right.Children.Add(_pageHost);
        Grid.SetColumn(right, 1);
        body.Children.Add(right);

        Grid.SetRow(body, 0);
        shell.Children.Add(body);
        var playerBar = BuildPlayerBar();
        Grid.SetRow(playerBar, 1);
        shell.Children.Add(playerBar);
        _mainView = shell;
        SetRoot(shell);
        RestoreNowPlaying();
        ShowPage("home");
    }

    /// 切主题会重建主界面/播放条，歌曲信息不能丢：把当前歌名/歌手/封面/
    /// 歌词预览/进度/收藏/播放态全部恢复到新播放条上。
    private void RestoreNowPlaying()
    {
        if (_current == null) return;
        _nowTitle.Text = _current.Title;
        _nowArtist.Text = _current.Artist;
        _lyricPreview.Text = _lyricIndex >= 0 && _lyricIndex < _lyrics.Count
            ? _lyrics[_lyricIndex].Text : _lyricsLoading ? "正在加载歌词…" : "";
        var ph = T.CoverPlaceholder(56, _current.Title);
        var phChild = ph.Child; ph.Child = null; _nowCover.Child = phChild;
        _ = LoadCover(_nowCover, _current.Cover, 56);
        var len = _player.LengthSec > 0 ? _player.LengthSec : _current.DurationSec;
        var pos = _player.PositionSec;
        if (len > 0) _progress.Value = pos / len * 1000;
        _timeText.Text = Fmt(pos); if (_totalText != null) _totalText.Text = Fmt(len);
        _playBtn.Content = _player.IsPlaying ? "❚❚" : "▶";
        UpdateFavButton();
    }

    /// 金标：已授权设备专属金色标识卡
    internal static Border GoldBadge()
    {
        var inner = new StackPanel { Spacing = 2 };
        inner.Children.Add(T.Text_("★ 已授权设备", 14, T.Gold, FontWeight.Bold));
        inner.Children.Add(T.Text_(Server.DeviceNickname, 12, T.Gold));
        return new Border
        {
            Background = T.B(Color.Parse(T.Light ? "#FFF3D6" : "#2A2113")),
            BorderBrush = T.B(T.Gold), BorderThickness = new Thickness(1),
            Padding = new Thickness(12, 8), Child = inner,
        };
    }

    private Button NavButton(string key, string label)
    {
        // 双字去图标：只留两个字，左侧选中竖条保留
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("4,*") };
        var bar = new Border { Background = Brushes.Transparent, Width = 4 };
        var labelTb = T.Text_(label, 16, T.Text2);
        labelTb.VerticalAlignment = VerticalAlignment.Center;
        labelTb.Margin = new Thickness(22, 0, 0, 0);
        Grid.SetColumn(bar, 0); Grid.SetColumn(labelTb, 1);
        grid.Children.Add(bar); grid.Children.Add(labelTb);
        var btn = new Button
        {
            Content = grid, Height = 48, CornerRadius = new CornerRadius(0),
            Background = Brushes.Transparent, BorderThickness = new Thickness(0),
            Padding = new Thickness(0), HorizontalContentAlignment = HorizontalAlignment.Stretch,
            HorizontalAlignment = HorizontalAlignment.Stretch,
            Focusable = false,
            Tag = (bar, labelTb),
        };
        btn.Click += (_, _) => { if (key == "playlists") _openPlaylist = null; ShowPage(key); };
        return btn;
    }

    private void ShowPage(string key)
    {
        // 同页刷新（点收藏/主题/歌单等按钮）保留滚动位置，不再跳回最顶
        var samePage = key == _page;
        if (_pageHost.Content is ScrollViewer oldSv)
            _pageScrollOffsets[_page] = oldSv.Offset;
        if ((key is "playlists" or "favorites") && !_loadingPlaylists) _ = LoadPlaylists();
        _page = key;
        foreach (var (k, btn) in _navBtns)
        {
            var (bar, label) = ((Border, TextBlock))btn.Tag!;
            var active = k == key;
            bar.Background = active ? T.B(T.Accent) : Brushes.Transparent;
            btn.Background = active ? T.B(T.Panel2) : Brushes.Transparent;
            label.Foreground = T.B(active ? T.Text : T.Text2);
            label.FontWeight = active ? FontWeight.SemiBold : FontWeight.Normal;
        }
        _pageHost.Content = key switch
        {
            "home" => HomePage(),
            "search" => SearchPage(),
            "playlists" => PlaylistsPage(),
            "favorites" => FavoritesPage(),
            "lyrics" => LyricsPage(),
            "settings" => SettingsPage(),
            _ => HomePage(),
        };
        if (samePage && _pageHost.Content is ScrollViewer newSv
            && _pageScrollOffsets.TryGetValue(key, out var off) && off.Y > 0)
        {
            // 等新页面布局完成再恢复，否则 Offset 会被钳到 0
            Dispatcher.UIThread.Post(() => newSv.Offset = off,
                DispatcherPriority.Loaded);
            newSv.LayoutUpdated += RestoreOnce;
            void RestoreOnce(object? s, EventArgs e)
            {
                newSv.LayoutUpdated -= RestoreOnce;
                newSv.Offset = off;
            }
        }
    }

    private ScrollViewer PageScroll(Control content) => new()
    {
        Content = new Border { Padding = new Thickness(24, 20), Child = content },
        HorizontalScrollBarVisibility = Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled,
    };

    private StackPanel SectionTitle(string title, string sub = "")
    {
        var s = new StackPanel { Spacing = 2, Margin = new Thickness(0, 0, 0, 14) };
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
        row.Children.Add(new Border { Width = 4, Height = 22, Background = T.B(T.Accent), VerticalAlignment = VerticalAlignment.Center });
        row.Children.Add(T.Text_(title, 21, T.Text, FontWeight.Bold));
        s.Children.Add(row);
        if (sub.Length > 0) s.Children.Add(T.Text_(sub, 13, T.Text2));
        return s;
    }

    private Control HomePage()
    {
        var stack = new StackPanel { Spacing = 22 };
        var hello = new StackPanel { Spacing = 4 };
        var hour = DateTime.Now.Hour;
        var greet = hour < 6 ? "夜深了" : hour < 12 ? "早上好" : hour < 18 ? "下午好" : "晚上好";
        hello.Children.Add(T.Text_($"{greet}，今天有好好吃饭吗", 26, T.Text, FontWeight.Bold));
        hello.Children.Add(T.Text_("来听点音乐放松吧", 14, T.Text2));
        stack.Children.Add(hello);

        stack.Children.Add(SectionTitle("推荐歌单", "点开即可播放，可保存到我的歌单"));
        var grid = new WrapPanel { Orientation = Orientation.Horizontal };
        if (_recommend.Count == 0)
            grid.Children.Add(T.Text_("正在加载推荐…", 14, T.Text2));
        foreach (var p in _recommend.Take(18))
        {
            var card = PlaylistCard(p.Name, p.Cover, p.Desc);
            var pid = p.Id; var pname = p.Name;
            card.PointerPressed += async (_, _) =>
            {
                Toast($"正在打开「{pname}」…");
                var songs = await Sources.KuwoPlaylistSongs(pid);
                if (songs.Count == 0) { Toast("这个歌单暂时打不开", true); return; }
                _openPlaylist = new Playlist { Id = 0, Name = pname, Songs = songs };
                ShowPage("playlists");
            };
            grid.Children.Add(card);
        }
        stack.Children.Add(grid);

        stack.Children.Add(SectionTitle("热门歌曲"));
        stack.Children.Add(SongList(_hotSongs, "正在加载热门歌曲…"));
        return PageScroll(stack);
    }

    private Border PlaylistCard(string name, string cover, string desc)
    {
        var size = CardCoverSize();
        var stack = new StackPanel { Spacing = 8, Width = size };
        var coverHost = new Border { Width = size, Height = size, Child = T.CoverPlaceholder(size, name) };
        _ = LoadCover(coverHost, cover, size);
        stack.Children.Add(coverHost);
        var nameTb = T.Text_(name, 14, T.Text, FontWeight.SemiBold);
        nameTb.TextWrapping = TextWrapping.Wrap; nameTb.MaxLines = 2;
        stack.Children.Add(nameTb);
        if (desc.Length > 0)
        {
            var d = T.Text_(desc, 12, T.Text3);
            d.TextWrapping = TextWrapping.Wrap; d.MaxLines = 2;
            stack.Children.Add(d);
        }
        return new Border
        {
            Background = T.B(T.Panel), BorderBrush = T.B(T.LineSoft), BorderThickness = new Thickness(1),
            Padding = new Thickness(10), Margin = new Thickness(0, 0, 14, 14),
            Child = stack, Cursor = new Cursor(StandardCursorType.Hand),
        };
    }

    internal async Task LoadCover(Border host, string url, double size)
    {
        if (string.IsNullOrEmpty(url)) return;
        try
        {
            if (!CoverCache.TryGetValue(url, out var bmp))
            {
                using var resp = await Server.Raw.GetAsync(url, HttpCompletionOption.ResponseHeadersRead);
                resp.EnsureSuccessStatusCode();
                if (resp.Content.Headers.ContentLength > 3_000_000) return;
                var bytes = await resp.Content.ReadAsByteArrayAsync();
                if (bytes.Length > 3_000_000) return;
                using var ms = new MemoryStream(bytes);
                bmp = Bitmap.DecodeToWidth(ms, 256);
                if (CoverCache.Count > 48) CoverCache.Clear();
                CoverCache[url] = bmp;
            }
            Dispatcher.UIThread.Post(() =>
            {
                host.Child = new Image
                {
                    Source = bmp, Width = size, Height = size, Stretch = Stretch.UniformToFill,
                };
            });
        }
        catch { }
    }

    private Control SongList(List<Song> songs, string emptyText, Playlist? owner = null)
    {
        var stack = new StackPanel { Spacing = 0 };
        if (songs.Count == 0)
        {
            stack.Children.Add(T.Text_(emptyText, 14, T.Text2));
            return stack;
        }
        for (var i = 0; i < songs.Count; i++)
            stack.Children.Add(SongRow(songs[i], i, songs, owner));
        return new Border
        {
            Background = T.B(T.Panel), BorderBrush = T.B(T.LineSoft), BorderThickness = new Thickness(1),
            Child = stack,
        };
    }

    private Border SongRow(Song song, int index, List<Song> context, Playlist? owner = null)
    {
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("44,52,*,160,56,116") };
        var num = T.Text_((index + 1).ToString("00"), 13, T.Text3, mono: true);
        num.HorizontalAlignment = HorizontalAlignment.Center;
        num.VerticalAlignment = VerticalAlignment.Center;
        var coverHost = new Border { Width = 42, Height = 42, Child = T.CoverPlaceholder(42, song.Title), VerticalAlignment = VerticalAlignment.Center };
        _ = LoadCover(coverHost, song.Cover, 42);
        var titleStack = new StackPanel { Spacing = 2, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(12, 0, 8, 0) };
        titleStack.Children.Add(T.Text_(song.Title, 15, T.Text, FontWeight.SemiBold));
        titleStack.Children.Add(T.Text_(song.Artist, 12, T.Text2));
        var album = T.Text_(song.Album, 13, T.Text2);
        album.VerticalAlignment = VerticalAlignment.Center;
        album.Margin = new Thickness(0, 0, 14, 0);
        var dur = T.Text_(song.DurationText, 13, T.Text2, mono: true);
        dur.VerticalAlignment = VerticalAlignment.Center;
        var actions = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 2, VerticalAlignment = VerticalAlignment.Center };
        var fav = T.IconBtn(IsFavorite(song) ? "♥" : "♡", 36, 16, "收藏");
        fav.Foreground = T.B(IsFavorite(song) ? T.Danger : T.Text2);
        fav.Click += async (_, _) => { await ToggleFavorite(song); ShowPage(_page); };
        var add = T.IconBtn("＋", 36, 16, "加入歌单");
        add.Click += (_, _) => ShowAddToPlaylist(song);
        var more = T.IconBtn("⋯", 36, 16, "更多");
        more.Click += (_, _) => ShowSongMenu(more, song, owner);
        actions.Children.Add(fav); actions.Children.Add(add); actions.Children.Add(more);

        Grid.SetColumn(num, 0); Grid.SetColumn(coverHost, 1); Grid.SetColumn(titleStack, 2);
        Grid.SetColumn(album, 3); Grid.SetColumn(dur, 4); Grid.SetColumn(actions, 5);
        foreach (var c in new Control[] { num, coverHost, titleStack, album, dur, actions })
            grid.Children.Add(c);

        var isCurrent = _current != null && _current.Key == song.Key;
        var row = new Border
        {
            Background = isCurrent ? T.B(T.RowCurrent) : Brushes.Transparent,
            BorderBrush = T.B(T.LineSoft), BorderThickness = new Thickness(0, 0, 0, 1),
            Padding = new Thickness(8, 7), Child = grid,
            Cursor = new Cursor(StandardCursorType.Hand),
        };
        if (isCurrent)
            ((TextBlock)titleStack.Children[0]).Foreground = T.B(T.Accent2);
        row.PointerPressed += async (_, e) =>
        {
            if (e.GetCurrentPoint(row).Properties.IsRightButtonPressed) return;
            _queue = context.Select(s => s.Clone()).ToList();
            _queueIndex = index;
            await PlayCurrent();
        };
        row.PointerEntered += (_, _) => { if (!isCurrent) row.Background = T.B(T.Panel2); };
        row.PointerExited += (_, _) => { if (!isCurrent) row.Background = Brushes.Transparent; };
        return row;
    }

    private Control SearchPage()
    {
        var stack = new StackPanel { Spacing = 16 };
        stack.Children.Add(SectionTitle("搜索", _searchResults.Count > 0 ? $"共 {_searchResults.Count} 首 · 只放完整版原唱" : "在顶部输入歌名或歌手"));
        stack.Children.Add(SongList(_searchResults, "还没有搜索结果"));
        return PageScroll(stack);
    }


    // ---- 搜索框弹出：热搜 + 搜索历史 ----
    private List<string> _hotKeywords = new();
    private bool _hotLoading;

    internal void RecordSearchHistory(string keyword)
    {
        keyword = keyword.Trim();
        if (keyword.Length == 0) return;
        Store.Settings.SearchHistory.RemoveAll(x =>
            string.Equals(x, keyword, StringComparison.OrdinalIgnoreCase));
        Store.Settings.SearchHistory.Insert(0, keyword);
        if (Store.Settings.SearchHistory.Count > 20)
            Store.Settings.SearchHistory.RemoveRange(20, Store.Settings.SearchHistory.Count - 20);
        Store.Save();
    }

    private async Task EnsureHotKeywords(Action refresh)
    {
        if (_hotKeywords.Count > 0 || _hotLoading) return;
        _hotLoading = true;
        try
        {
            var songs = _hotSongs.Count > 0 ? _hotSongs : await Sources.KuwoHot();
            _hotKeywords = songs
                .Select(x => string.IsNullOrEmpty(x.Artist) ? x.Title : $"{x.Title} {x.Artist}")
                .Where(x => !string.IsNullOrWhiteSpace(x))
                .Distinct().Take(12).ToList();
        }
        catch { _hotKeywords = new(); }
        _hotLoading = false;
        refresh();
    }

    /// 点击/聚焦搜索框弹出热搜与历史；点词条直接搜索；Esc/失焦关闭；触屏可点。
    internal void AttachSearchPopup(TextBox box, Func<string, Task> onSearch)
    {
        // 搜索框右侧 ×：有内容才显示，点后清空、聚焦保留、热搜弹窗留着
        var clearBtn = new Button
        {
            Content = "✕", Width = 36, Height = 36, MinWidth = 36,
            Padding = new Thickness(0), Margin = new Thickness(0, 0, 4, 0),
            Background = Brushes.Transparent, Foreground = T.B(T.Text2),
            BorderThickness = new Thickness(0), FontSize = 15,
            HorizontalContentAlignment = HorizontalAlignment.Center,
            VerticalContentAlignment = VerticalAlignment.Center,
            Focusable = false, IsVisible = !string.IsNullOrEmpty(box.Text),
        };
        ToolTip.SetTip(clearBtn, "清除");
        box.InnerRightContent = clearBtn;
        var content = new StackPanel { Spacing = 10 };
        var popup = new Avalonia.Controls.Primitives.Popup
        {
            PlacementTarget = box,
            Placement = Avalonia.Controls.PlacementMode.Bottom,
            IsLightDismissEnabled = true,
            Child = new Border
            {
                Background = T.B(T.Panel), BorderBrush = T.B(T.Line),
                BorderThickness = new Thickness(1), Padding = new Thickness(16),
                Width = 460, MaxHeight = 540,
                // ScrollViewer 必须自己限高，否则 Popup 按内容全高测量、
                // 热搜列表被裁掉且滑不动；限高后滚轮/触摸/拖滚动条都能滑
                Child = new ScrollViewer
                {
                    Content = content, MaxHeight = 506,
                    VerticalScrollBarVisibility =
                        Avalonia.Controls.Primitives.ScrollBarVisibility.Auto,
                    HorizontalScrollBarVisibility =
                        Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled,
                },
            },
        };

        void Refresh()
        {
            content.Children.Clear();
            // 历史
            var histHead = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
            histHead.Children.Add(T.Text_("搜索历史", 15, T.Text, FontWeight.SemiBold));
            if (Store.Settings.SearchHistory.Count > 0)
            {
                var clear = T.Btn("清空", height: 40);
                clear.Click += (_, _) =>
                {
                    Store.Settings.SearchHistory.Clear();
                    Store.Save();
                    Refresh();
                };
                Grid.SetColumn(clear, 1);
                histHead.Children.Add(clear);
            }
            content.Children.Add(histHead);
            if (Store.Settings.SearchHistory.Count == 0)
                content.Children.Add(T.Text_("暂无搜索历史", 13, T.Text2));
            else
            {
                var wrap = new WrapPanel();
                foreach (var kw in Store.Settings.SearchHistory.ToList())
                {
                    var chipRow = new StackPanel
                    {
                        Orientation = Orientation.Horizontal, Spacing = 0,
                        Margin = new Thickness(0, 0, 8, 8),
                    };
                    var chip = T.Btn(kw, height: 40);
                    chip.Click += async (_, _) =>
                    {
                        popup.IsOpen = false;
                        box.Text = kw;
                        await onSearch(kw);
                    };
                    var del = T.Btn("✕", height: 40);
                    del.MinWidth = 40;
                    del.Padding = new Thickness(6, 0);
                    del.Click += (_, _) =>
                    {
                        Store.Settings.SearchHistory.Remove(kw);
                        Store.Save();
                        Refresh();
                    };
                    chipRow.Children.Add(chip);
                    chipRow.Children.Add(del);
                    wrap.Children.Add(chipRow);
                }
                content.Children.Add(wrap);
            }
            // 热搜
            content.Children.Add(T.Text_("热搜", 15, T.Text, FontWeight.SemiBold));
            if (_hotKeywords.Count == 0)
                content.Children.Add(T.Text_(_hotLoading ? "热搜加载中…"
                    : NetWatch.IsOffline ? "热搜加载失败：网络已断开，恢复后自动重试"
                    : "热搜暂未加载，点搜索框重试", 13, NetWatch.IsOffline ? T.Danger : T.Text2));
            else
            {
                for (var i = 0; i < _hotKeywords.Count; i++)
                {
                    var kw = _hotKeywords[i];
                    var row = T.Btn($"{i + 1}. {kw}", height: 40);
                    row.HorizontalAlignment = HorizontalAlignment.Stretch;
                    row.HorizontalContentAlignment = HorizontalAlignment.Left;
                    row.Click += async (_, _) =>
                    {
                        popup.IsOpen = false;
                        box.Text = kw;
                        await onSearch(kw);
                    };
                    content.Children.Add(row);
                }
            }
        }

        void Show()
        {
            Refresh();
            popup.IsOpen = true;
            _ = EnsureHotKeywords(Refresh);
        }
        box.GotFocus += (_, _) => Show();
        // 无论什么时候点击都弹：已有内容、已聚焦再次点击、清空后、切页面回来。
        // 隧道+handledEventsToo 保证 TextBox 内部处理后也收到；
        // 点击会先触发弹窗 light-dismiss，延后一帧再开才不会被关掉。
        // 只 Esc / 点外部 / 回车搜索才收起，输入文字不收。
        box.AddHandler(Avalonia.Input.InputElement.PointerPressedEvent,
            (_, _) => Dispatcher.UIThread.Post(() => { if (!popup.IsOpen) Show(); }),
            Avalonia.Interactivity.RoutingStrategies.Tunnel, handledEventsToo: true);
        box.KeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape) popup.IsOpen = false;
            else if (e.Key == Key.Enter) popup.IsOpen = false;
        };
        box.TextChanged += (_, _) =>
        {
            clearBtn.IsVisible = !string.IsNullOrEmpty(box.Text);
        };
        clearBtn.Click += (_, _) =>
        {
            box.Text = "";
            clearBtn.IsVisible = false;
            box.Focus();
            // 点击 × 会触发弹窗 light-dismiss，延后一帧再开，热搜保留
            Dispatcher.UIThread.Post(Show);
        };
    }

    private int _searchGen;
    private async Task DoSearch(string keyword)
    {
        var gen = ++_searchGen;
        keyword = keyword.Trim();
        if (keyword.Length == 0) return;
        RecordSearchHistory(keyword);
        ShowPage("search");
        Toast($"正在搜索「{keyword}」…");
        try
        {
            var (results, anyOk) = await Sources.SearchAllChecked(keyword);
            if (gen != _searchGen) return;
            _searchResults = results;
            if (_page == "search") ShowPage("search");
            if (_searchResults.Count == 0)
                Toast(anyOk ? "没搜到，换个关键词试试"
                            : $"搜索失败：{NetWatch.DisconnectHint}", true);
        }
        catch (Exception ex) { Toast(NetWatch.Friendly(ex, "搜索"), true); }
    }

    private Playlist? FavoritesPlaylist =>
        _playlists.FirstOrDefault(p => p.Kind == "favorites" || p.Name is "我的收藏" or "我喜欢的音乐" or "我喜欢");

    private bool IsFavorite(Song s) =>
        FavoritesPlaylist?.Songs.Any(x => Match.Normalize(x.Title) == Match.Normalize(s.Title) &&
            Match.Normalize(x.Artist) == Match.Normalize(s.Artist)) ?? false;

    private async Task ToggleFavorite(Song song)
    {
        try
        {
            var fav = FavoritesPlaylist;
            if (fav == null)
            {
                fav = await Server.CreatePlaylist("我的收藏", new List<Song> { song.Clone() });
                _playlists.Add(fav);
                Toast(Server.RestrictedDevice ? "已收藏，保存在本机" : "已收藏，云端已备份");
            }
            else if (IsFavorite(song))
            {
                fav.Songs.RemoveAll(x => Match.Normalize(x.Title) == Match.Normalize(song.Title) &&
                    Match.Normalize(x.Artist) == Match.Normalize(song.Artist));
                await Server.UpdatePlaylist(fav);
                Toast("已取消收藏");
            }
            else
            {
                fav.Songs.Add(song.Clone());
                await Server.UpdatePlaylist(fav);
                Toast(Server.RestrictedDevice ? "已收藏，保存在本机" : "已收藏，云端已备份");
            }
            Store.BackupPlaylists(_playlists);
            UpdateFavButton();
        }
        catch (Exception ex) { Toast(NetWatch.Friendly(ex, "收藏"), true); }
    }

    private Control FavoritesPage()
    {
        var stack = new StackPanel { Spacing = 16 };
        stack.Children.Add(SectionTitle("我的收藏", Server.RestrictedDevice ? "保存在本机设备" : "与手机版共用，云端自动备份"));
        var fav = FavoritesPlaylist;
        stack.Children.Add(SongList(fav?.Songs ?? new(), "还没有收藏，点歌曲右侧的 ♡ 收藏", fav));
        return PageScroll(stack);
    }

    private Control PlaylistsPage()
    {
        var stack = new StackPanel { Spacing = 16 };
        if (_openPlaylist != null)
        {
            var head = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
            var titleStack = new StackPanel { Spacing = 4 };
            titleStack.Children.Add(T.Text_(_openPlaylist.Name, 24, T.Text, FontWeight.Bold));
            titleStack.Children.Add(T.Text_($"共 {_openPlaylist.Songs.Count} 首", 13, T.Text2));
            Grid.SetColumn(titleStack, 0);
            var btns = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, VerticalAlignment = VerticalAlignment.Center };
            var playAll = T.Btn("▶ 播放全部", primary: true);
            playAll.Click += async (_, _) =>
            {
                if (_openPlaylist.Songs.Count == 0) return;
                _queue = _openPlaylist.Songs.Select(s => s.Clone()).ToList();
                _queueIndex = 0;
                await PlayCurrent();
            };
            btns.Children.Add(playAll);
            if (_openPlaylist.Id == 0)
            {
                var save = T.Btn("保存到我的歌单");
                save.Click += async (_, _) =>
                {
                    try
                    {
                        var created = await Server.CreatePlaylist(_openPlaylist.Name,
                            _openPlaylist.Songs.Select(s => s.Clone()).ToList());
                        _playlists.Add(created);
                        _openPlaylist = created;
                        Store.BackupPlaylists(_playlists);
                        Toast(Server.RestrictedDevice ? "已保存到我的歌单（本机）" : "已保存到我的歌单，云端已备份");
                        ShowPage("playlists");
                    }
                    catch (Exception ex) { Toast(NetWatch.Friendly(ex, "保存"), true); }
                };
                btns.Children.Add(save);
            }
            var back = T.Btn("返回歌单列表");
            back.Click += (_, _) => { _openPlaylist = null; ShowPage("playlists"); };
            btns.Children.Add(back);
            Grid.SetColumn(btns, 1);
            head.Children.Add(titleStack); head.Children.Add(btns);
            stack.Children.Add(head);
            stack.Children.Add(SongList(_openPlaylist.Songs, "这个歌单是空的", _openPlaylist));
            return PageScroll(stack);
        }

        stack.Children.Add(SectionTitle("我的歌单", Server.RestrictedDevice ? "保存在本机设备，不使用管理员歌单" : "与手机版共用账号，云端同步与备份"));
        var newRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 0 };
        var nameBox = T.Input("新歌单名称");
        nameBox.Width = 300;
        var createBtn = T.Btn("新建歌单", primary: true, height: 42);
        createBtn.Click += async (_, _) =>
        {
            var name = nameBox.Text?.Trim() ?? "";
            if (name.Length == 0) { Toast("先填歌单名称", true); return; }
            try
            {
                var created = await Server.CreatePlaylist(name, new List<Song>());
                _playlists.Add(created);
                Store.BackupPlaylists(_playlists);
                Toast("歌单已创建");
                ShowPage("playlists");
            }
            catch (Exception ex) { Toast(NetWatch.Friendly(ex, "创建歌单"), true); }
        };
        var saveQueue = T.Btn("把当前队列存为歌单", height: 42);
        saveQueue.Click += async (_, _) =>
        {
            if (_queue.Count == 0) { Toast("当前没有播放队列", true); return; }
            try
            {
                var name = $"队列 {DateTime.Now:MM-dd HH:mm}";
                var created = await Server.CreatePlaylist(name, _queue.Select(s => s.Clone()).ToList());
                _playlists.Add(created);
                Store.BackupPlaylists(_playlists);
                Toast("已保存当前队列");
                ShowPage("playlists");
            }
            catch (Exception ex) { Toast(NetWatch.Friendly(ex, "保存"), true); }
        };
        var refreshBtn = T.Btn(Server.RestrictedDevice ? "刷新本机歌单" : "刷新同步", height: 42);
        refreshBtn.Click += async (_, _) =>
        {
            refreshBtn.IsEnabled = false;
            await LoadPlaylists();
            Toast(Server.RestrictedDevice ? $"本机共 {_playlists.Count} 个歌单" : $"已同步 {_playlists.Count} 个歌单");
            ShowPage("playlists");
        };
        newRow.Children.Add(nameBox); newRow.Children.Add(createBtn);
        newRow.Children.Add(new Border { Width = 12 });
        newRow.Children.Add(refreshBtn);
        newRow.Children.Add(new Border { Width = 12 });
        newRow.Children.Add(saveQueue);
        stack.Children.Add(newRow);

        var grid = new WrapPanel { Orientation = Orientation.Horizontal };
        foreach (var pl in _playlists)
        {
            var cover = pl.Songs.FirstOrDefault()?.Cover ?? "";
            var card = PlaylistCard(pl.Name, cover, Server.RestrictedDevice ? $"{pl.Songs.Count} 首 · 本机保存" : $"{pl.Songs.Count} 首 · 云端备份");
            var captured = pl;
            card.PointerPressed += (_, _) => { _openPlaylist = captured; ShowPage("playlists"); };
            grid.Children.Add(card);
        }
        if (_playlists.Count == 0)
            grid.Children.Add(T.Text_("还没有歌单，新建一个吧", 14, T.Text2));
        stack.Children.Add(grid);
        return PageScroll(stack);
    }

    private Control LyricsPage()
    {
        var root = new Grid { ColumnDefinitions = new ColumnDefinitions("3*,1*") };
        var left = new StackPanel { Spacing = 14, Margin = new Thickness(0, 0, 16, 0) };
        var head = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto") };
        var title = SectionTitle("歌词",
            _current == null ? "播放歌曲后这里显示歌词" : $"{_current.Title} · {_current.Artist}");
        Grid.SetColumn(title, 0); head.Children.Add(title);
        var zoom = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 6, VerticalAlignment = VerticalAlignment.Top };
        var zoomOut = T.Btn("A-", height: 36);
        zoomOut.Click += (_, _) => ZoomLyrics(-0.1);
        var zoomIn = T.Btn("A+", height: 36);
        zoomIn.Click += (_, _) => ZoomLyrics(0.1);
        zoom.Children.Add(zoomOut); zoom.Children.Add(zoomIn);
        Grid.SetColumn(zoom, 1); head.Children.Add(zoom);
        left.Children.Add(head);
        var host = new Border
        {
            Background = T.B(T.Panel), BorderBrush = T.B(T.LineSoft), BorderThickness = new Thickness(1),
            Padding = new Thickness(28, 22), Child = BuildLyricStack(big: false),
            MinHeight = 420,
        };
        _lyricHost = host;
        left.Children.Add(host);
        Grid.SetColumn(left, 0); root.Children.Add(left);
        var side = BuildLyricSidePanel();
        Grid.SetColumn(side, 1); root.Children.Add(side);
        return PageScroll(root);
    }

    internal void ZoomLyrics(double delta)
    {
        Store.Settings.LyricScale = Math.Clamp(Store.Settings.LyricScale + delta, 0.6, 2.0);
        Store.Save();
        if (_page == "lyrics") ShowPage("lyrics");
        _fullLyrics?.RefreshLyricsDebounced();
        _screenLyrics?.RefreshSong();
    }

    internal void ZoomScreenLyrics(double delta)
    {
        if (_screenLyrics != null) _screenLyrics.Zoom(delta);
        else
        {
            Store.Settings.ScreenLyricsScale =
                Math.Clamp(Store.Settings.ScreenLyricsScale + delta, 0.6, 4.0);
            Store.Save();
            Toast($"屏幕歌词大小 {Store.Settings.ScreenLyricsScale * 100:0}%");
        }
        if (_page == "settings") ShowPage("settings");
    }

    private string _lyricSideTitle = "我的歌单";
    private List<Song> _lyricSideSongs = new();
    private Control BuildLyricSidePanel()
    {
        var panel = new Border
        {
            Background = T.B(T.Panel), BorderBrush = T.B(T.LineSoft),
            BorderThickness = new Thickness(1), Padding = new Thickness(14),
        };
        var stack = new StackPanel { Spacing = 10 };
        stack.Children.Add(T.Text_("搜索歌曲", 15, T.Text, FontWeight.SemiBold));
        var box = T.Input("歌名、歌手");
        var btn = T.Btn("搜索", primary: true, height: 40);
        async void DoSearch()
        {
            btn.IsEnabled = false;
            var results = await SearchExternal(box.Text ?? "");
            _lyricSideSongs = results;
            _lyricSideTitle = $"搜索结果 · {results.Count} 首";
            ShowPage("lyrics");
        }
        btn.Click += (_, _) => DoSearch();
        box.KeyDown += (_, e) => { if (e.Key == Key.Enter) DoSearch(); };
        AttachSearchPopup(box, kw => { box.Text = kw; DoSearch(); return Task.CompletedTask; });
        stack.Children.Add(box); stack.Children.Add(btn);
        stack.Children.Add(T.Text_("我的歌单", 15, T.Text, FontWeight.SemiBold));
        foreach (var pl in _playlists.Take(8))
        {
            var b = T.Btn($"{pl.Name}（{pl.Songs.Count}）", height: 36);
            b.HorizontalAlignment = HorizontalAlignment.Stretch;
            var captured = pl;
            b.Click += (_, _) =>
            {
                _lyricSideSongs = captured.Songs;
                _lyricSideTitle = captured.Name;
                ShowPage("lyrics");
            };
            stack.Children.Add(b);
        }
        var refresh = T.Btn("刷新同步", height: 36);
        refresh.Click += async (_, _) => { await LoadPlaylists(); ShowPage("lyrics"); };
        stack.Children.Add(refresh);
        if (_lyricSideSongs.Count == 0 && _queue.Count > 0)
        { _lyricSideSongs = _queue; _lyricSideTitle = "播放队列"; }
        stack.Children.Add(T.Text_(_lyricSideTitle, 14, T.Text, FontWeight.SemiBold));
        var list = new StackPanel { Spacing = 2 };
        for (var i = 0; i < _lyricSideSongs.Count; i++)
        {
            var song = _lyricSideSongs[i]; var idx = i;
            var isCurrent = _current?.Key == song.Key;
            var rowGrid = new Grid { ColumnDefinitions = new ColumnDefinitions("38,*") };
            var thumb = CoverThumb(song, 34);
            Grid.SetColumn(thumb, 0); rowGrid.Children.Add(thumb);
            var rowText = new StackPanel
            {
                Margin = new Thickness(8, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center,
                Children =
                {
                    T.Text_(song.Title, 13, isCurrent ? T.Accent2 : T.Text),
                    T.Text_($"{song.Artist} · {song.DurationText}", 11, T.Text2),
                },
            };
            Grid.SetColumn(rowText, 1); rowGrid.Children.Add(rowText);
            var row = new Border
            {
                Background = isCurrent ? T.B(T.RowCurrent) : Brushes.Transparent,
                Padding = new Thickness(8, 6), Cursor = new Cursor(StandardCursorType.Hand),
                Child = rowGrid,
            };
            var context = _lyricSideSongs;
            row.PointerPressed += (_, _) => PlayFromList(context, idx);
            list.Children.Add(row);
        }
        stack.Children.Add(new ScrollViewer
        {
            Content = list, MaxHeight = Math.Max(420, Bounds.Height - 340),
            HorizontalScrollBarVisibility = Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled,
        });
        panel.Child = stack;
        return panel;
    }

    /// 右侧列表歌曲封面缩略图（占位 + 异步加载，缓存共用）
    internal Border CoverThumb(Song song, double size = 38)
    {
        var host = new Border
        {
            Width = size, Height = size, Child = T.CoverPlaceholder(size, song.Title),
            VerticalAlignment = VerticalAlignment.Center,
        };
        _ = LoadCover(host, song.Cover, size);
        return host;
    }

    // 逐字渲染缓存：同一行内只重绘当前行颜色，不重建整栈（防卡顿）
    private StackPanel? _lyricCacheStack;
    private TextBlock? _lyricCacheCurrent;
    private string _lyricCacheKey = "";

    private void PaintCurrentLine(TextBlock tb, bool big)
    {
        if (_lyricIndex < 0 || _lyricIndex >= _lyrics.Count) return;
        var line = _lyrics[_lyricIndex];
        var now = _player.PositionSec + CurrentOffset();
        var end = _lyricIndex + 1 < _lyrics.Count ? _lyrics[_lyricIndex + 1].Time : line.Time + 5;
        var prog = WordTimer.LineProgress(now, line.Time, end);
        var spans = WordTimer.CharSpans(line.Text);
        var inlines = tb.Inlines!;
        for (var c = 0; c < Math.Min(inlines.Count, line.Text.Length); c++)
        {
            var (cs, ce) = spans[c];
            var cp = ce > cs ? (prog - cs) / (ce - cs) : (prog >= ce ? 1 : 0);
            if (inlines[c] is Avalonia.Controls.Documents.Run run)
                run.Foreground = T.B(T.LyricSweep(cp));
        }
    }

    internal StackPanel BuildLyricStack(bool big, double viewportHeight = 0)
    {
        var cacheKey = $"{big}|{_lyricIndex}|{_lyrics.Count}|{Store.Settings.LyricScale}|{(int)viewportHeight / 40}|{_current?.Key}|{T.Light}";
        if (_lyrics.Count > 0 && _lyricCacheStack != null && _lyricCacheCurrent != null
            && _lyricCacheKey == cacheKey)
        {
            // 只重绘当前行逐字颜色，其余行控件原样复用
            PaintCurrentLine(_lyricCacheCurrent, big);
            if (_lyricCacheStack.Parent is Border oldHost) oldHost.Child = null;
            else if (_lyricCacheStack.Parent is ContentControl oldCc) oldCc.Content = null;
            return _lyricCacheStack;
        }
        var stack = new StackPanel { Spacing = big ? 16 : 10, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
        if (_lyrics.Count == 0)
        {
            stack.Children.Add(T.Text_(_current == null ? "暂无歌词" : _lyricsLoading ? "正在加载歌词…" : "暂无歌词", big ? 28 : 15, T.Text2));
            if (big && _current != null && _lyricsLoading)
                stack.Children.Add(T.Text_("多音源投票匹配中，稍等一下", 16, T.Text3));
            if (_current != null && !_lyricsLoading)
            {
                var retry = T.Btn("重新加载歌词", primary: true, height: 40);
                retry.Click += (_, _) => RetryLyrics();
                stack.Children.Add(retry);
            }
            return stack;
        }
        var now = _player.PositionSec + CurrentOffset();
        // 自动居中：当前行始终在歌词区正中间。行数按可用高度算并取奇数，
        // 开头/结尾用透明占位行补齐，当前行不贴顶也不贴底。
        var visible = 9;
        if (big && viewportHeight > 0)
        {
            // 行高按显式 LineHeight 算（普通行30*scale+间距16，当前行44*scale），
            // 之前按字号22估算偏小，栈比可视区高、被顶偏下且下方行被裁。
            // viewportHeight 已是扣掉标题/进度/底栏后的歌词区高度。
            var scale = Store.Settings.LyricScale;
            var lineH = 30 * scale + 16;
            var currentExtra = 14 * scale;
            visible = Math.Clamp((int)((viewportHeight - currentExtra) / lineH), 5, 31);
            if (visible % 2 == 0) visible--;
        }
        var half = visible / 2;
        var start = _lyricIndex - half;
        var endIdx = start + visible;
        for (var i = start; i < endIdx; i++)
        {
            if (i < 0 || i >= _lyrics.Count)
            {
                stack.Children.Add(new TextBlock
                {
                    Text = "　", FontFamily = T.Font, TextAlignment = TextAlignment.Center,
                    FontSize = (big ? 22 : 15) * Store.Settings.LyricScale,
                    LineHeight = (big ? 30 : 21) * Store.Settings.LyricScale,
                    Foreground = Brushes.Transparent,
                });
                continue;
            }
            var line = _lyrics[i];
            var isCurrent = i == _lyricIndex;
            var tb = new TextBlock
            {
                FontFamily = T.Font, TextAlignment = TextAlignment.Center,
                TextWrapping = TextWrapping.Wrap, HorizontalAlignment = HorizontalAlignment.Center,
                LineHeight = (big ? (isCurrent ? 44 : 30) : (isCurrent ? 28 : 21)) * Store.Settings.LyricScale,
            };
            if (isCurrent)
            {
                var end = i + 1 < _lyrics.Count ? _lyrics[i + 1].Time : line.Time + 5;
                var p = WordTimer.LineProgress(now, line.Time, end);
                var spans = WordTimer.CharSpans(line.Text);
                for (var c = 0; c < line.Text.Length; c++)
                {
                    var (cs, ce) = spans[c];
                    var cp = ce > cs ? (p - cs) / (ce - cs) : (p >= ce ? 1 : 0);
                    tb.Inlines!.Add(new Avalonia.Controls.Documents.Run(line.Text[c].ToString())
                    {
                        Foreground = T.B(T.LyricSweep(cp)),
                        FontSize = (big ? 34 : 21) * Store.Settings.LyricScale,
                        FontWeight = FontWeight.Bold,
                    });
                }
            }
            else
            {
                tb.Text = line.Text;
                tb.FontSize = (big ? 22 : 15) * Store.Settings.LyricScale;
                tb.LineHeight = (big ? 30 : 21) * Store.Settings.LyricScale;
                tb.FontWeight = FontWeight.Normal;
                // 上下行完整显示：已唱和未唱都显示，中间不丢行
                // （之前未来行透明，下半部空白像缺行）。未唱略淡区分。
                tb.Foreground = T.B(big && i > _lyricIndex ? T.Text3 : T.Text2);
            }
            stack.Children.Add(tb);
            if (isCurrent) _lyricCacheCurrent = tb;
        }
        _lyricCacheStack = stack;
        _lyricCacheKey = cacheKey;
        return stack;
    }

    private double CurrentOffset() =>
        _current != null && Store.Settings.LyricOffsets.TryGetValue(_current.Key, out var o) ? o : 0;

    private void AdjustOffset(double delta)
    {
        if (_current == null) return;
        Store.Settings.LyricOffsets[_current.Key] = CurrentOffset() + delta;
        Store.Save();
        Toast($"歌词偏移 {CurrentOffset():+0.0;-0.0;0.0} 秒");
        if (_page == "lyrics") ShowPage("lyrics");
    }

    private Control SettingsPage()
    {
        var stack = new StackPanel { Spacing = 18, MaxWidth = 820, HorizontalAlignment = HorizontalAlignment.Stretch };
        stack.Children.Add(SectionTitle("设置"));

        var themeCard = new StackPanel { Spacing = 12 };
        themeCard.Children.Add(T.Text_("主题", 16, T.Text, FontWeight.SemiBold));
        themeCard.Children.Add(T.Text_("白色主题清爽明亮，深色主题护眼。切换立即生效并记住。", 13, T.Text2));
        var themeRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        foreach (var (key, label) in new[] { ("dark", "深色主题"), ("light", "白色主题") })
        {
            var b = T.Btn(label, height: 40);
            b.Width = 130;
            T.SetPrimary(b, Store.Settings.Theme == key);
            var captured = key;
            b.Click += (_, _) =>
            {
                Store.Settings.Theme = captured;
                Store.Save();
                T.Apply(captured == "light");
                Background = T.B(T.Bg);
                Application.Current!.RequestedThemeVariant = captured == "light"
                    ? Avalonia.Styling.ThemeVariant.Light : Avalonia.Styling.ThemeVariant.Dark;
                BuildMain();
                ShowPage("settings");
                Toast(captured == "light" ? "已切换白色主题" : "已切换深色主题");
            };
            themeRow.Children.Add(b);
        }
        themeCard.Children.Add(themeRow);
        stack.Children.Add(T.Card(themeCard));

        var lyricCard = new StackPanel { Spacing = 12 };
        lyricCard.Children.Add(T.Text_("歌词", 16, T.Text, FontWeight.SemiBold));
        lyricCard.Children.Add(T.Text_("中文逐字扫过，其他语言行级时间对齐。屏幕歌词可拖动，锁定后点击穿透。", 13, T.Text2));
        var lyricRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        var screen = T.Btn(_screenLyrics == null ? "打开屏幕歌词" : "关闭屏幕歌词");
        screen.Click += (_, _) => { ToggleScreenLyrics(_screenLyrics == null); ShowPage("settings"); };
        var full = T.Btn("全屏歌词模式");
        full.Click += (_, _) => OpenFullscreenLyrics();
        lyricRow.Children.Add(screen); lyricRow.Children.Add(full);
        lyricCard.Children.Add(lyricRow);
        var sizeRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, VerticalAlignment = VerticalAlignment.Center };
        var sizeLabel = T.Text_("屏幕歌词大小", 13, T.Text2);
        sizeLabel.Width = 96; sizeLabel.VerticalAlignment = VerticalAlignment.Center;
        sizeRow.Children.Add(sizeLabel);
        var sizeOut = T.Btn("A-"); sizeOut.Width = 56;
        sizeOut.Click += (_, _) => ZoomScreenLyrics(-0.1);
        var sizeIn = T.Btn("A+"); sizeIn.Width = 56;
        sizeIn.Click += (_, _) => ZoomScreenLyrics(0.1);
        sizeRow.Children.Add(sizeOut);
        var sizePct = T.Text_($"{Store.Settings.ScreenLyricsScale * 100:0}%", 13, T.Text);
        sizePct.Width = 56; sizePct.TextAlignment = TextAlignment.Center;
        sizePct.VerticalAlignment = VerticalAlignment.Center;
        sizeRow.Children.Add(sizePct);
        sizeRow.Children.Add(sizeIn);
        var resetPos = T.Btn("重置位置");
        resetPos.Click += (_, _) =>
        {
            if (_screenLyrics != null) _screenLyrics.ResetPosition();
            else
            {
                Store.Settings.ScreenLyricsX = -1;
                Store.Settings.ScreenLyricsY = -1;
                Store.Save();
                Toast("屏幕歌词位置已重置，下次打开回底部居中");
            }
        };
        resetPos.Width = 96;
        sizeRow.Children.Add(resetPos);
        lyricCard.Children.Add(sizeRow);
        var sizeHint = T.Text_("也可点击悬浮歌词调大小（含未读大小，最大与已读同大），边框不超出屏幕、最高占屏高60%", 12, T.Text2);
        sizeHint.TextWrapping = TextWrapping.Wrap;
        lyricCard.Children.Add(sizeHint);
        var autoRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, VerticalAlignment = VerticalAlignment.Center };
        var autoLabel = T.Text_("开机自启动", 13, T.Text2);
        autoLabel.Width = 96; autoLabel.VerticalAlignment = VerticalAlignment.Center;
        autoRow.Children.Add(autoLabel);
        var autoBtn = T.Btn(Store.Settings.AutoStart ? "已开启（后台保活）" : "已关闭");
        autoBtn.Click += (_, _) =>
        {
            Store.Settings.AutoStart = !Store.Settings.AutoStart;
            Store.Save();
            ApplyAutoStart();
            Toast(Store.Settings.AutoStart
                ? "开机自启动已开启，后台最低保活" : "开机自启动已关闭");
            ShowPage("settings");
        };
        autoRow.Children.Add(autoBtn);
        var autoHint = T.Text_("开机自动进托盘后台，不弹窗；双击图标唤醒", 12, T.Text2);
        autoHint.VerticalAlignment = VerticalAlignment.Center;
        autoHint.TextWrapping = TextWrapping.Wrap;
        autoRow.Children.Add(autoHint);
        lyricCard.Children.Add(autoRow);
        stack.Children.Add(T.Card(lyricCard));

        var updateCard = new StackPanel { Spacing = 12 };
        updateCard.Children.Add(T.Text_("版本与更新", 16, T.Text, FontWeight.SemiBold));
        updateCard.Children.Add(T.Text_($"当前版本 {Server.AppVersion} · 程序自动接收下发通知与更新", 13, T.Text2));
        var checkBtn = T.Btn("检查更新", primary: true);
        checkBtn.Click += async (_, _) => await CheckUpdate(manual: true);
        var siteBtn = T.Btn("打开官网");
        siteBtn.Click += (_, _) => OpenWebsite();
        var updateRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
        updateRow.Children.Add(checkBtn); updateRow.Children.Add(siteBtn);
        updateCard.Children.Add(updateRow);
        stack.Children.Add(T.Card(updateCard));

        var accountCard = new StackPanel { Spacing = 8 };
        accountCard.Children.Add(T.Text_("账号", 16, T.Text, FontWeight.SemiBold));
        if (Server.RestrictedDevice)
        {
            accountCard.Children.Add(T.Text_($"昵称 {Server.DeviceNickname}", 13, T.Text2));
            accountCard.Children.Add(GoldBadge());
            accountCard.Children.Add(T.Text_(Server.DeviceInfo, 13, T.Text2));
        }
        else
        {
            accountCard.Children.Add(T.Text_(
                $"昵称 {(string.IsNullOrEmpty(Server.Nickname) ? Server.DeviceNickname : Server.Nickname)} · 账号 {Server.Username}", 13, T.Text2));
        }
        if (!Server.RestrictedDevice)
        {
            var logout = T.Btn("退出登录", danger: true);
            logout.Click += (_, _) =>
            {
                Server.Token = null;
                Server.DeveloperCredit = false;
                Server.RestrictedDevice = false;
                Server.Username = ""; Server.Nickname = "";
                _entered = false;
                _player.Stop();
                ShowAuth("unknown");
            };
            accountCard.Children.Add(logout);
        }
        stack.Children.Add(T.Card(accountCard));
        return PageScroll(stack);
    }

    // ================= 播放条 =================
    private Border BuildPlayerBar()
    {
        var bar = new Border
        {
            Background = T.B(T.Rail),
            BorderBrush = T.B(T.Line), BorderThickness = new Thickness(0, 1, 0, 0),
            Padding = new Thickness(18, 8),
        };
        var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("280,Auto,*,Auto") };

        _nowTitle = T.Text_("未在播放", 15, T.Text, FontWeight.SemiBold);
        _nowArtist = T.Text_("选择一首歌开始", 12, T.Text2);
        _lyricPreview = T.Text_("", 13, T.Accent2);
        _timeText = T.Text_("0:00", 12, T.Text2, mono: true);
        var nowGrid = new Grid { ColumnDefinitions = new ColumnDefinitions("56,*") };
        _nowCover = T.CoverPlaceholder(56);
        Grid.SetColumn(_nowCover, 0);
        var nowText = new StackPanel { Spacing = 3, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(12, 0, 8, 0) };
        nowText.Children.Add(_nowTitle);
        nowText.Children.Add(_nowArtist);
        nowText.Children.Add(_lyricPreview);
        // 点击歌词进全屏歌词（歌词页与歌词/全屏按钮已删）
        _lyricPreview.Cursor = new Cursor(StandardCursorType.Hand);
        ToolTip.SetTip(_lyricPreview, "点击进入全屏歌词");
        _lyricPreview.PointerPressed += (_, _) => OpenFullscreenLyrics();
        _nowTitle.Cursor = new Cursor(StandardCursorType.Hand);
        _nowTitle.PointerPressed += (_, _) => OpenFullscreenLyrics();
        Grid.SetColumn(nowText, 1);
        nowGrid.Children.Add(_nowCover); nowGrid.Children.Add(nowText);
        Grid.SetColumn(nowGrid, 0);
        grid.Children.Add(nowGrid);

        var controls = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Center };
        var prev = T.IconBtn("|◀", 44, 15, "上一首");
        prev.Click += (_, _) => PlayPrev();
        _playBtn = T.IconBtn("▶", 44, 19, "播放/暂停（空格）");
        T.SetPrimary(_playBtn, true);
        _playBtn.Click += (_, _) => TogglePlay();
        var next = T.IconBtn("▶|", 44, 15, "下一首");
        next.Click += (_, _) => PlayNext(auto: false);
        _favBtn = T.IconBtn("♡", 40, 18, "收藏");
        _favBtn.Click += async (_, _) =>
        {
            if (_current != null) { await ToggleFavorite(_current); ShowPage(_page); }
        };
        controls.Children.Add(prev); controls.Children.Add(_playBtn);
        controls.Children.Add(next); controls.Children.Add(_favBtn);
        Grid.SetColumn(controls, 1);
        grid.Children.Add(controls);

        var progressStack = new Grid
        {
            ColumnDefinitions = new ColumnDefinitions("Auto,*,Auto"),
            VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(18, 0),
        };
        _progress = new Slider
        {
            Minimum = 0, Maximum = 1000, Value = 0, Height = 28,
            VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(10, 0),
        };
        // Slider 模板会吞掉普通 Pointer 事件，必须隧道阶段监听才能拖动 seek
        _progress.AddHandler(InputElement.PointerPressedEvent, (_, _) => _seeking = true,
            Avalonia.Interactivity.RoutingStrategies.Tunnel);
        _progress.AddHandler(InputElement.PointerReleasedEvent, (_, _) =>
        {
            if (!_seeking) return;
            _seeking = false;
            var len = _player.LengthSec > 0 ? _player.LengthSec : _current?.DurationSec ?? 0;
            if (len > 0) _player.Seek(len * _progress.Value / 1000);
        }, Avalonia.Interactivity.RoutingStrategies.Tunnel);
        _progress.ValueChanged += (_, e) =>
        {
            if (!_seeking) return;
            var len = _player.LengthSec > 0 ? _player.LengthSec : _current?.DurationSec ?? 0;
            if (len > 0) _timeText.Text = Fmt(len * e.NewValue / 1000); if (_totalText != null) _totalText.Text = Fmt(len);
        };
        _timeText.VerticalAlignment = VerticalAlignment.Center;
        var totalText = T.Text_("", 12, T.Text2, mono: true);
        totalText.VerticalAlignment = VerticalAlignment.Center;
        _totalText = totalText;
        Grid.SetColumn(_timeText, 0);
        Grid.SetColumn(_progress, 1);
        Grid.SetColumn(totalText, 2);
        progressStack.Children.Add(_timeText);
        progressStack.Children.Add(_progress);
        progressStack.Children.Add(totalText);
        Grid.SetColumn(progressStack, 2);
        grid.Children.Add(progressStack);

        var right = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Right };
        _modeBtn = T.IconBtn(ModeGlyph(), 52, 13, "播放模式：" + ModeName(), 40);
        _modeBtn.Click += (_, _) =>
        {
            Store.Settings.PlayMode = Store.Settings.PlayMode switch
            {
                "sequence" => "shuffle",
                "shuffle" => "repeat1",
                _ => "sequence",
            };
            Store.Save();
            _modeBtn.Content = ModeGlyph();
            ToolTip.SetTip(_modeBtn, "播放模式：" + ModeName());
            Toast("播放模式：" + ModeName());
        };
        var screenBtn = T.IconBtn("屏幕", 52, 13, "屏幕歌词", 40);
        screenBtn.Click += (_, _) => ToggleScreenLyrics(_screenLyrics == null);
        // 全屏按钮常驻底栏，不用再点歌词找入口
        var fullBtn = T.IconBtn("全屏", 52, 13, "全屏歌词", 40);
        fullBtn.Click += (_, _) => OpenFullscreenLyrics();
        // 音量条已删（用系统音量），右侧顺序/屏幕/全屏常驻
        right.Children.Add(_modeBtn); right.Children.Add(screenBtn); right.Children.Add(fullBtn);
        Grid.SetColumn(right, 3);
        grid.Children.Add(right);

        bar.Child = grid;
        return bar;
    }

    private string ModeGlyph() => Store.Settings.PlayMode switch
    { "shuffle" => "随机", "repeat1" => "单曲", _ => "顺序" };
    private string ModeName() => Store.Settings.PlayMode switch
    { "shuffle" => "随机播放", "repeat1" => "单曲循环", _ => "顺序播放" };

    // ================= 播放逻辑 =================
    private int _playGen;
    private async Task PlayCurrent()
    {
        var gen = ++_playGen;
        if (_queueIndex < 0 || _queueIndex >= _queue.Count) return;
        var song = _queue[_queueIndex];
        _current = song;
        _lyrics = new(); _lyricIndex = -1; _lyricsLoading = true; _lyricsFailed = false;
        _nowTitle.Text = song.Title;
        _nowArtist.Text = song.Artist;
        _lyricPreview.Text = "正在解析完整版原唱…";
        var _ph = T.CoverPlaceholder(50, song.Title); var _phChild = _ph.Child; _ph.Child = null; _nowCover.Child = _phChild;
        _ = LoadCover(_nowCover, song.Cover, 50);
        _ = LoadLyrics(song);
        UpdateFavButton();
        if (_page is "home" or "search" or "playlists" or "favorites" or "lyrics") ShowPage(_page);
        try
        {
            var (url, networkFailed) = await Sources.ResolvePlayUrlChecked(song);
            if (gen != _playGen) return;
            if (string.IsNullOrEmpty(url))
            {
                if (networkFailed)
                {
                    NetWatch.SetOffline();
                    _lyricPreview.Text = NetWatch.DisconnectHint;
                    Toast($"播放失败：{NetWatch.DisconnectHint}", true);
                }
                else
                {
                    _lyricPreview.Text = "没有找到完整版原唱，已拒绝播放试听片段";
                    Toast($"「{song.Title}」没有完整版原唱，不播放试听", true);
                }
                return;
            }
            song.Url = url;
            _songStartedAt = DateTime.UtcNow;
            _player.Init();
            _player.SetVolume(Store.Settings.Volume);
            _player.Play(url);
            _playBtn.Content = "❚❚";
            _lyricPreview.Text = _lyrics.Count > 0 && _lyricIndex >= 0 ? _lyrics[_lyricIndex].Text : "";
            _screenLyrics?.RefreshSong();
            _fullLyrics?.RefreshSong();
        }
        catch (Exception ex)
        {
            Toast(NetWatch.Friendly(ex, "播放"), true);
        }
    }

    private async Task LoadLyrics(Song song)
    {
        _lyricsLoading = true; _lyricsFailed = false;
        try
        {
            var lines = await Sources.FetchLyrics(song);
            if (lines.Count == 0)
            {
                await Task.Delay(1500);
                if (_current?.Key != song.Key) return;
                lines = await Sources.FetchLyrics(song);
            }
            if (_current?.Key != song.Key) return;
            _lyrics = lines;
            _lyricIndex = -1;
            _lyricsLoading = false;
            _lyricsFailed = lines.Count == 0;
            if (_page == "lyrics") ShowPage("lyrics");
            _screenLyrics?.RefreshSong();
            _fullLyrics?.RefreshSong();
        }
        catch
        {
            if (_current?.Key != song.Key) return;
            _lyricsLoading = false; _lyricsFailed = true;
            if (_page == "lyrics") ShowPage("lyrics");
            _fullLyrics?.RefreshSong();
        }
    }
    internal bool LyricsLoading => _lyricsLoading;
    internal void RetryLyrics() { if (_current != null) _ = LoadLyrics(_current); }

    private void TogglePlay()
    {
        if (_current == null)
        {
            if (_queue.Count > 0) { _queueIndex = Math.Max(0, _queueIndex); _ = PlayCurrent(); }
            else if (_hotSongs.Count > 0)
            {
                _queue = _hotSongs.Select(s => s.Clone()).ToList();
                _queueIndex = 0;
                _ = PlayCurrent();
            }
            return;
        }
        if (_player.IsPlaying) { _player.Pause(); _playBtn.Content = "▶"; }
        else { _player.Resume(); _playBtn.Content = "❚❚"; }
    }

    private DateTime _lastAutoNext = DateTime.MinValue;
    private DateTime _songStartedAt = DateTime.MinValue;
    private int _rapidSkipCount;
    private void PlayNext(bool auto)
    {
        if (_queue.Count == 0) return;
        if (auto)
        {
            // 防连环切：自动切歌至少间隔 2 秒；连续 3 首开播 6 秒内就结束
            // （音源全失效）就停下报错，不无限循环切歌。
            var nowT = DateTime.UtcNow;
            if ((nowT - _lastAutoNext).TotalSeconds < 2) return;
            _lastAutoNext = nowT;
            if (_songStartedAt != DateTime.MinValue &&
                (nowT - _songStartedAt).TotalSeconds < 6)
            {
                if (++_rapidSkipCount >= 3)
                {
                    _rapidSkipCount = 0;
                    _player.Stop();
                    _playBtn.Content = "▶";
                    Toast("连续多首无法播放，已停止自动切歌，请换一首试试", true);
                    return;
                }
            }
            else _rapidSkipCount = 0;
        }
        if (auto && Store.Settings.PlayMode == "repeat1")
        {
            // EndReached 后 Seek+Resume 不重启，必须重新 PlayCurrent
            _ = PlayCurrent();
            return;
        }
        if (Store.Settings.PlayMode == "shuffle" && _queue.Count > 1)
        {
            int next;
            do { next = Random.Shared.Next(_queue.Count); } while (next == _queueIndex);
            _queueIndex = next;
        }
        else _queueIndex = (_queueIndex + 1) % _queue.Count;
        _ = PlayCurrent();
    }

    private void PlayPrev()
    {
        if (_queue.Count == 0) return;
        if (_player.PositionSec > 4) { _player.Seek(0); return; }
        _queueIndex = (_queueIndex - 1 + _queue.Count) % _queue.Count;
        _ = PlayCurrent();
    }

    private void UpdateFavButton()
    {
        if (_current == null) return;
        var fav = IsFavorite(_current);
        _favBtn.Content = fav ? "♥" : "♡";
        _favBtn.Foreground = T.B(fav ? T.Danger : T.Text2);
    }

    private int _endedHandledGen = -1;
    private void OnTick()
    {
        if (!_entered || _current == null) return;
        var pos = _player.PositionSec;
        var len = _player.LengthSec;
        if (!_seeking && len > 0)
        {
            var pv = pos / len * 1000;
            if (Math.Abs(_progress.Value - pv) > 0.5) _progress.Value = pv;
        }
        var _tt = Fmt(pos); if (_timeText.Text != _tt) _timeText.Text = _tt;
        var _tl = Fmt(len > 0 ? len : _current.DurationSec);
        if (_totalText != null && _totalText.Text != _tl) _totalText.Text = _tl;
        var glyph = _player.IsPlaying ? "❚❚" : "▶";
        if (!Equals(_playBtn.Content, glyph)) _playBtn.Content = glyph;

        var now = pos + CurrentOffset();
        var idx = -1;
        for (var i = 0; i < _lyrics.Count; i++)
        {
            if (_lyrics[i].Time <= now) idx = i;
            else break;
        }
        if (idx != _lyricIndex)
        {
            _lyricIndex = idx;
            _lyricPreview.Text = idx >= 0 ? _lyrics[idx].Text : "";
            if (_page == "lyrics" && _lyricHost != null)
                _lyricHost.Child = BuildLyricStack(big: false);
        }
        else if (_page == "lyrics" && idx >= 0
                 && _lyricHost != null && (DateTime.UtcNow - _lastLyricPaint).TotalMilliseconds >= 50)
        {
            _lastLyricPaint = DateTime.UtcNow;
            _lyricHost.Child = BuildLyricStack(big: false);
        }
        _screenLyrics?.Tick(pos, _lyrics, _lyricIndex, CurrentOffset());
        _fullLyrics?.Tick(pos, _lyrics, _lyricIndex, CurrentOffset());
        // 兜底：网络流 EndReached 偶发不触发时，按时长判定结束走播放模式
        if (len > 10 && pos >= len - 0.4 && !_player.IsPlaying
            && _endedHandledGen != _playGen)
        {
            _endedHandledGen = _playGen;
            PlayNext(auto: true);
        }
    }

    private static string Fmt(double sec)
    {
        if (sec < 0 || double.IsNaN(sec)) sec = 0;
        var s = (int)sec;
        return $"{s / 60}:{s % 60:00}";
    }

    internal Song? CurrentSong => _current;
    internal List<Song> QueueSongs => _queue;
    internal int QueueIndex => _queueIndex;
    internal List<Playlist> AllPlaylists => _playlists;
    internal List<Song> SearchResults => _searchResults;
    internal void PlayFromList(List<Song> context, int index)
    {
        if (index < 0 || index >= context.Count) return;
        _queue = context.Select(s => s.Clone()).ToList();
        _queueIndex = index;
        _ = PlayCurrent();
    }
    internal async Task<List<Song>> SearchExternal(string keyword)
    {
        await DoSearch(keyword);
        return _searchResults;
    }
    internal List<LyricLine> CurrentLyrics => _lyrics;
    internal int CurrentLyricIndex => _lyricIndex;
    internal double PositionSec => _player.PositionSec;
    internal double LengthSecExternal => _player.LengthSec > 0 ? _player.LengthSec : _current?.DurationSec ?? 0;
    internal double OffsetSec => CurrentOffset();
    internal bool IsPlayingNow => _player.IsPlaying;
    internal void TogglePlayExternal() => TogglePlay();
    internal void NextExternal() => PlayNext(false);
    internal void SeekExternal(double frac)
    {
        var len = _player.LengthSec > 0 ? _player.LengthSec : _current?.DurationSec ?? 0;
        if (len > 0) _player.Seek(len * Math.Clamp(frac, 0, 1));
    }
    internal void PrevExternal() => PlayPrev();

    private void ToggleScreenLyrics(bool open)
    {
        if (open && _screenLyrics == null)
        {
            _screenLyrics = new ScreenLyricsWindow(this);
            _screenLyrics.Closed += (_, _) =>
            {
                _screenLyrics = null;
                Store.Settings.ScreenLyrics = false;
                Store.Save();
            };
            _screenLyrics.Show();
            Store.Settings.ScreenLyrics = true;
            Store.Save();
            Toast("屏幕歌词已打开，可拖动；右键锁定/关闭");
        }
        else if (!open && _screenLyrics != null)
        {
            Store.Settings.ScreenLyricsLocked = false;
            Store.Save();
            _screenLyrics.Close();
        }
    }

    private void OpenFullscreenLyrics()
    {
        try
        {
            if (_current != null && _lyrics.Count == 0 && !_lyricsLoading)
                RetryLyrics();
            if (_fullLyrics != null) { _fullLyrics.Activate(); _fullLyrics.RefreshSong(); return; }
            _fullLyrics = new FullscreenLyricsWindow(this);
            _fullLyrics.Closed += (_, _) => _fullLyrics = null;
            _fullLyrics.Show();
        }
        catch (Exception ex) { _fullLyrics = null; Toast("全屏歌词打开失败：" + ex.Message, true); }
    }

    // ================= 数据加载 =================
    private bool _loadingHome;
    private async Task LoadHome()
    {
        if (_loadingHome) return; _loadingHome = true;
        try
        {
            var hotTask = Sources.KuwoHot();
            var recTask = Sources.KuwoRecommend();
            _hotSongs = await hotTask;
            _recommend = await recTask;
            if (_hotSongs.Count == 0)
            {
                try { _hotSongs = await Sources.KuwoSearch("热门", 30); } catch { }
            }
            // 首页全空多半是断联：探活确认，横幅提示（恢复后自动刷新首页/热搜）
            if (_hotSongs.Count == 0 && _recommend.Count == 0)
                await NetWatch.Probe();
            if (_page == "home") ShowPage("home");
        }
        catch { NetWatch.SetOffline(); }
        finally { _loadingHome = false; }
    }

    private bool _loadingPlaylists;
    private async Task LoadPlaylists()
    {
        if (_loadingPlaylists) return; _loadingPlaylists = true;
        try
        {
            _playlists = await Server.GetPlaylists();
            Store.BackupPlaylists(_playlists);
            UpdateFavButton();
            if (_page is "playlists" or "favorites") ShowPage(_page);
        }
        catch (ApiException ex) when (ex.Status is 401 or 403)
        {
            if (Server.RestrictedDevice)
            {
                _entered = false;
                _player.Stop();
                ShowAuth("revoked");
                _ = PollDeviceStatus();
            }
            else Toast("登录已过期，请重新登录", true);
        }
        catch (Exception ex)
        {
            Toast(NetWatch.Friendly(ex, "歌单加载"), true);
        }
        finally { _loadingPlaylists = false; }
    }

    private void ShowAddToPlaylist(Song song)
    {
        var win = new Window
        {
            Title = "加入歌单", Width = 380, Height = 440,
            Background = T.B(T.Bg), FontFamily = T.Font,
            WindowStartupLocation = WindowStartupLocation.CenterOwner,
            CanResize = false,
        };
        var stack = new StackPanel { Spacing = 10, Margin = new Thickness(20) };
        stack.Children.Add(T.Text_($"把「{song.Title}」加入歌单", 16, T.Text, FontWeight.SemiBold));
        foreach (var pl in _playlists)
        {
            var b = T.Btn($"{pl.Name}（{pl.Songs.Count} 首）", height: 42);
            b.HorizontalContentAlignment = HorizontalAlignment.Left;
            var captured = pl;
            b.Click += async (_, _) =>
            {
                try
                {
                    if (captured.Songs.Any(x => Match.Normalize(x.Title) == Match.Normalize(song.Title) &&
                        Match.Normalize(x.Artist) == Match.Normalize(song.Artist)))
                    { Toast("这首已经在歌单里了"); win.Close(); return; }
                    captured.Songs.Add(song.Clone());
                    await Server.UpdatePlaylist(captured);
                    Store.BackupPlaylists(_playlists);
                    Toast(Server.RestrictedDevice ? $"已加入「{captured.Name}」（本机）" : $"已加入「{captured.Name}」，云端已备份");
                    win.Close();
                }
                catch (Exception ex) { Toast(NetWatch.Friendly(ex, "加入歌单"), true); }
            };
            stack.Children.Add(b);
        }
        if (_playlists.Count == 0)
            stack.Children.Add(T.Text_("还没有歌单，先去我的歌单新建", 14, T.Text2));
        win.Content = new ScrollViewer { Content = stack };
        win.ShowDialog(this);
    }

    private void ShowSongMenu(Button anchor, Song song, Playlist? owner)
    {
        var menu = new ContextMenu();
        var play = new MenuItem { Header = "播放" };
        play.Click += async (_, _) =>
        {
            _queue = new List<Song> { song.Clone() };
            _queueIndex = 0;
            await PlayCurrent();
        };
        var fav = new MenuItem { Header = IsFavorite(song) ? "取消收藏" : "收藏" };
        fav.Click += async (_, _) => { await ToggleFavorite(song); ShowPage(_page); };
        var add = new MenuItem { Header = "加入歌单" };
        add.Click += (_, _) => ShowAddToPlaylist(song);
        menu.Items.Add(play); menu.Items.Add(fav); menu.Items.Add(add);
        if (owner != null && owner.Id > 0)
        {
            var remove = new MenuItem { Header = "从歌单移除" };
            remove.Click += async (_, _) =>
            {
                try
                {
                    owner.Songs.Remove(song);
                    await Server.UpdatePlaylist(owner);
                    Store.BackupPlaylists(_playlists);
                    Toast("已移除");
                    ShowPage(_page);
                }
                catch (Exception ex) { Toast(NetWatch.Friendly(ex, "移除"), true); }
            };
            menu.Items.Add(remove);
        }
        menu.Open(anchor);
    }

    // ================= 通知 / 更新 / 下发 =================
    internal void Toast(string message, bool error = false)
    {
        Dispatcher.UIThread.Post(() =>
        {
            var card = new Border
            {
                Background = T.B(T.Panel3),
                BorderBrush = T.B(error ? T.Danger : T.Accent),
                BorderThickness = new Thickness(3, 1, 1, 1),
                Padding = new Thickness(16, 12), MaxWidth = 420,
                Child = T.Text_(message, 14, T.Text),
            };
            ((TextBlock)card.Child).TextWrapping = TextWrapping.Wrap;
            _toasts.Children.Add(card);
            _ = Task.Delay(4200).ContinueWith(_ =>
                Dispatcher.UIThread.Post(() => _toasts.Children.Remove(card)));
        });
    }

    private async Task CheckNoticeAndUpdate()
    {
        var notice = await Server.GetNotice();
        if (notice != null && notice.Value.id != Store.Settings.LastNoticeId)
        {
            Store.Settings.LastNoticeId = notice.Value.id;
            Store.Save();
            ShowNoticeDialog(notice.Value.title, notice.Value.body);
        }
        await CheckUpdate(manual: false);
    }

    private void ShowNoticeDialog(string title, string body)
    {
        Dispatcher.UIThread.Post(() =>
        {
            var win = new Window
            {
                Title = "公告", Width = 520, Height = 420,
                Background = T.B(T.Bg), FontFamily = T.Font,
                WindowStartupLocation = WindowStartupLocation.CenterOwner,
            };
            var stack = new StackPanel { Spacing = 14, Margin = new Thickness(26) };
            stack.Children.Add(T.Text_(string.IsNullOrEmpty(title) ? "公告" : title, 22, T.Text, FontWeight.Bold));
            var bodyTb = T.Text_(body, 15, T.Text2);
            bodyTb.TextWrapping = TextWrapping.Wrap;
            stack.Children.Add(new ScrollViewer { Content = bodyTb, MaxHeight = 260 });
            var ok = T.Btn("知道了", primary: true, height: 44);
            ok.HorizontalAlignment = HorizontalAlignment.Stretch;
            ok.Click += (_, _) => win.Close();
            stack.Children.Add(ok);
            win.Content = stack;
            win.ShowDialog(this);
        });
    }

    private void OpenWebsite()
    {
        try
        {
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
            { FileName = "https://chinakl.github.io/klmusic/", UseShellExecute = true });
        }
        catch (Exception ex) { Toast("打开官网失败：" + ex.Message, true); }
    }

    private void SystemNotify(string title, string body)
    {
        // Windows 系统通知（气泡），失败静默，应用内提醒兜底
        try
        {
            var ps = "Add-Type -AssemblyName System.Windows.Forms; " +
                "$n=New-Object System.Windows.Forms.NotifyIcon; " +
                "$n.Icon=[System.Drawing.SystemIcons]::Information; $n.Visible=$true; " +
                $"$n.ShowBalloonTip(8000,'{title.Replace("'", "")}','{body.Replace("'", "")}'," +
                "[System.Windows.Forms.ToolTipIcon]::Info); Start-Sleep 9; $n.Dispose()";
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
            {
                FileName = "powershell", Arguments = "-NoProfile -WindowStyle Hidden -Command \"" + ps + "\"",
                UseShellExecute = false, CreateNoWindow = true,
            });
        }
        catch { }
    }

    private bool _updating;
    private async Task CheckUpdate(bool manual)
    {
        if (_updating) return;
        try
        {
            var (has, version, url, sha, notes, mandatory) = await Server.CheckUpdate();
            if (!has)
                (has, version, url, sha, notes, mandatory) = await Server.CheckPublicUpdate();
            if (!has)
            {
                if (manual) Toast("已经是最新版本");
                return;
            }
            if (Store.Settings.LastUpdateNotified != version)
            {
                Store.Settings.LastUpdateNotified = version;
                Store.Save();
                Toast($"发现新版本 {version}，可在设置页更新或打开官网下载");
                SystemNotify("KL Music 有新版本", $"版本 {version} 已发布，打开软件即可更新");
            }
            var win = new Window
            {
                Title = "发现新版本", Width = 520, Height = 400,
                Background = T.B(T.Bg), FontFamily = T.Font,
                WindowStartupLocation = WindowStartupLocation.CenterOwner,
                CanResize = false,
            };
            var stack = new StackPanel { Spacing = 14, Margin = new Thickness(26) };
            stack.Children.Add(T.Text_($"KL Music {version}", 24, T.Text, FontWeight.Bold));
            var notesTb = T.Text_(string.IsNullOrEmpty(notes) ? "新版本已发布" : notes, 14, T.Text2);
            notesTb.TextWrapping = TextWrapping.Wrap;
            stack.Children.Add(new ScrollViewer { Content = notesTb, MaxHeight = 190 });
            var progress = T.Text_("", 13, T.Accent2);
            stack.Children.Add(progress);
            var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
            #if WINLATOR
            var now = T.Btn("立即更新", primary: true, height: 46);
#else
            var now = T.Btn("立即更新", primary: true, height: 46);
#endif
            var later = T.Btn("稍后", height: 46);
            later.IsEnabled = !mandatory;
            later.Click += (_, _) => win.Close();
            now.Click += async (_, _) =>
            {
                try
                {
                    _updating = true;
                    now.IsEnabled = false;
                    if (string.IsNullOrEmpty(sha) || sha.Length != 64)
                    { progress.Text = "更新包缺少校验信息，已取消"; _updating = false; now.IsEnabled = true; return; }
                    var safeVersion = System.Text.RegularExpressions.Regex.Replace(version, @"[^0-9.]", "");
                    var full = url.StartsWith("https://") ? url : url.StartsWith("/") ? Server.Base + url : "";
                    if (full.Length == 0)
                    { progress.Text = "更新地址不安全，已取消"; _updating = false; now.IsEnabled = true; return; }
                    bool isExe = full.EndsWith(".exe", StringComparison.OrdinalIgnoreCase);
                    if (!isExe)
                    {
                        // 差分更新优先：只下改动文件；失败自动回退整包
                        var staging = await PatchUpdate.TryPrepareStagingAsync(full, version,
                            t => Avalonia.Threading.Dispatcher.UIThread.Post(() => progress.Text = t));
                        if (staging != null)
                        {
                            var sexe = Path.Combine(staging, "KLMusic.exe");
                            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                            {
                                FileName = sexe, UseShellExecute = true, WorkingDirectory = staging,
                                Arguments = $"--apply-update \"{AppContext.BaseDirectory.TrimEnd(Path.DirectorySeparatorChar)}\" {Environment.ProcessId}",
                            });
                            progress.Text = "下载完成，正在自动安装并重启…";
                            await Task.Delay(600);
                            DisposeTray(); Environment.Exit(0); // 先清托盘图标再退，不留幽灵图标
                            return;
                        }
                    }
                    var dest = Path.Combine(Path.GetTempPath(), isExe ? $"KLMusic-Setup-{safeVersion}.exe" : $"KLMusic-Update-{safeVersion}.zip");
                    await MultiDownload.DownloadAsync(full, dest, t => Avalonia.Threading.Dispatcher.UIThread.Post(() => progress.Text = t));
                    progress.Text = "正在校验…";
                    var hash = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(await File.ReadAllBytesAsync(dest))).ToLowerInvariant();
                    if (!string.Equals(hash, sha, StringComparison.OrdinalIgnoreCase))
                    { progress.Text = "校验失败，已取消更新"; _updating = false; now.IsEnabled = true; return; }
                    if (isExe)
                    {
                        progress.Text = "校验通过，正在启动安装程序…";
                        System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo { FileName = dest, Arguments = "/S", UseShellExecute = true });
                    }
                    else
                    {
                        progress.Text = "校验通过，正在解压新版…";
                        var dir = Path.Combine(Path.GetTempPath(), $"KLMusic-{safeVersion}");
                        if (Directory.Exists(dir)) Directory.Delete(dir, true);
                        System.IO.Compression.ZipFile.ExtractToDirectory(dest, dir);
                        var exe = Directory.GetFiles(dir, "KLMusic.exe", SearchOption.AllDirectories).FirstOrDefault();
                        if (exe == null) { progress.Text = "更新包内未找到程序"; _updating = false; now.IsEnabled = true; return; }
                        System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                        {
                            FileName = exe, UseShellExecute = true, WorkingDirectory = Path.GetDirectoryName(exe),
                            Arguments = $"--apply-update \"{AppContext.BaseDirectory.TrimEnd(Path.DirectorySeparatorChar)}\" {Environment.ProcessId}",
                        });
                    }
                    progress.Text = "下载完成，正在自动安装并重启…";
                    await Task.Delay(600);
                    DisposeTray(); Environment.Exit(0); // 先清托盘图标再退，不留幽灵图标
                }
                catch (Exception ex)
                {
                    progress.Text = "更新失败：" + ex.Message + "（已下载部分保留，再点更新断点续传）";
                    _updating = false;
                    now.IsEnabled = true;
                }
            };
            row.Children.Add(now); row.Children.Add(later);
            stack.Children.Add(row);
            win.Content = stack;
            if (mandatory) win.Closing += (_, e) => { if (!_updating) e.Cancel = true; };
            win.ShowDialog(this);
        }
        catch (Exception ex)
        {
            if (manual) Toast(NetWatch.Friendly(ex, "检查更新"), true);
        }
    }

    private long _eventSeq;
    private bool _eventsRunning;
    private async Task EventsLoop()
    {
        if (_eventsRunning) return;
        _eventsRunning = true;
        while (true)
        {
            try
            {
                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(70));
                var seq = await Server.WaitEvents(_eventSeq, cts.Token);
                if (seq > _eventSeq)
                {
                    var first = _eventSeq == 0;
                    _eventSeq = seq;
                    if (!first && _entered)
                    {
                        await CheckNoticeAndUpdate();
                        _ = LoadPlaylists();
                        if (Server.RestrictedDevice)
                        {
                            try
                            {
                                var st = (await DeviceAuth.RequestStatus()).Status;
                                if (st == "revoked")
                                {
                                    _entered = false;
                                    _player.Stop();
                                    Dispatcher.UIThread.Post(() => ShowAuth("revoked"));
                                    _ = PollDeviceStatus();
                                }
                            }
                            catch { }
                        }
                    }
                }
            }
            catch
            {
                // 断联时 8 秒重试（与横幅探活同频），在线异常 20 秒
                await Task.Delay(TimeSpan.FromSeconds(NetWatch.IsOffline ? 8 : 20));
            }
            await Task.Delay(TimeSpan.FromSeconds(2));
        }
    }
}
