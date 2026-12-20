using System.Runtime.InteropServices;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Threading;

namespace KLMusic.Desktop;

/// 屏幕歌词：桌面悬浮、透明底、逐字扫过、可拖动、可锁定点击穿透。
/// 点击悬浮歌词显示调大小工具栏：已读大小 + 未读(下一句)大小，
/// 未读最大与已读同大；窗口边框不超屏幕，最高占屏高 60%，长句自动撑高不遮挡。
public sealed class ScreenLyricsWindow : Window
{
    private readonly MainWindow _main;
    private readonly TextBlock _line = new()
    {
        FontFamily = T.Font, FontSize = 30, FontWeight = FontWeight.Bold,
        TextAlignment = TextAlignment.Center, TextWrapping = TextWrapping.Wrap,
        Foreground = new SolidColorBrush(Color.Parse("#EAF2FF")),
    };
    private readonly TextBlock _next = new()
    {
        FontFamily = T.Font, FontSize = 26, FontWeight = FontWeight.SemiBold,
        Foreground = new SolidColorBrush(Color.Parse("#DCE9FA")),
        TextAlignment = TextAlignment.Center, TextWrapping = TextWrapping.Wrap,
    };
    private readonly StackPanel _toolbar = new()
    {
        Orientation = Orientation.Horizontal, Spacing = 6,
        HorizontalAlignment = HorizontalAlignment.Center, IsVisible = false,
    };
    private readonly TextBlock _scaleLabel = new()
    {
        FontFamily = T.Font, FontSize = 13, VerticalAlignment = VerticalAlignment.Center,
        Foreground = new SolidColorBrush(Colors.White), MinWidth = 86,
        TextAlignment = TextAlignment.Center,
    };
    private readonly TextBlock _nextLabel = new()
    {
        FontFamily = T.Font, FontSize = 13, VerticalAlignment = VerticalAlignment.Center,
        Foreground = new SolidColorBrush(Colors.White), MinWidth = 86,
        TextAlignment = TextAlignment.Center,
    };
    // 描边层：四向偏移的黑字垫在正文下，任意桌面背景都看得清
    private readonly TextBlock[] _lineOutline = MakeOutline();
    private readonly TextBlock[] _nextOutline = MakeOutline();
    private static TextBlock[] MakeOutline() => Enumerable.Range(0, 4).Select(_ => new TextBlock
    {
        FontFamily = T.Font, FontWeight = FontWeight.Bold,
        TextAlignment = TextAlignment.Center, TextWrapping = TextWrapping.Wrap,
        Foreground = new SolidColorBrush(Color.FromArgb(235, 0, 0, 0)),
        IsHitTestVisible = false,
    }).ToArray();
    private static Grid Outlined(TextBlock main, TextBlock[] outline)
    {
        var g = new Grid();
        var offs = new[] { (-2.0, 0.0), (2.0, 0.0), (0.0, -2.0), (0.0, 2.0) };
        for (var i = 0; i < outline.Length; i++)
        {
            outline[i].Margin = new Thickness(offs[i].Item1, offs[i].Item2, -offs[i].Item1, -offs[i].Item2);
            g.Children.Add(outline[i]);
        }
        // 阴影：正文再加一层柔和投影，悬浮在亮色背景上也不糊
        main.Effect = new Avalonia.Media.DropShadowEffect
        {
            Color = Colors.Black, Opacity = 0.85, BlurRadius = 6,
            OffsetX = 0, OffsetY = 2,
        };
        g.Children.Add(main);
        return g;
    }
    private bool _locked;
    private Border? _border;
    private bool _idleHidden; // 5 秒未操作：隐藏背景 + 点击穿透
    private DateTime _lastActivity = DateTime.UtcNow;
    private bool _mouseWasDown;
    private bool _clamping;
    private bool _toolbarShown;
    private double _desiredHeight = 140;
    private string _measureKey = "";
    private PointerPressedEventArgs? _pressArgs;
    private Point _pressPoint;
    private bool _dragging;
    private DispatcherTimer? _hideTimer;
    private const double EdgeMargin = 16; // 左右边距，边框最大不超屏幕
    private const double MaxScreenHeightRatio = 0.60; // 最高占屏高 60%
    private const double ToolbarHeight = 48;

    public ScreenLyricsWindow(MainWindow main)
    {
        _main = main;
        Title = "屏幕歌词";
        Width = 900; Height = 140;
        SystemDecorations = SystemDecorations.None;
        TransparencyLevelHint = new[] { WindowTransparencyLevel.Transparent };
        Background = Brushes.Transparent;
        Topmost = true;
        ShowInTaskbar = false;
        CanResize = false;

        Button ToolBtn(string label, Action act)
        {
            var b = T.Btn(label, height: 40); // 触屏可点高度
            b.MinWidth = 52;
            b.Padding = new Thickness(10, 0);
            b.Click += (_, _) => { act(); Activity(); RestartHideTimer(); };
            return b;
        }
        _toolbar.Children.Add(ToolBtn("已读 A-", () => Zoom(-0.1)));
        _toolbar.Children.Add(_scaleLabel);
        _toolbar.Children.Add(ToolBtn("已读 A+", () => Zoom(0.1)));
        _toolbar.Children.Add(ToolBtn("未读 A-", () => ZoomNext(-0.05)));
        _toolbar.Children.Add(_nextLabel);
        _toolbar.Children.Add(ToolBtn("未读 A+", () => ZoomNext(0.05)));
        _toolbar.Children.Add(ToolBtn("重置", () => ResetPosition()));
        _toolbar.Children.Add(ToolBtn("锁定", () => SetLocked(true)));
        _toolbar.Children.Add(ToolBtn("关闭", () => Close()));

        var stack = new StackPanel { Spacing = 4, VerticalAlignment = VerticalAlignment.Center };
        stack.Children.Add(_toolbar);
        stack.Children.Add(Outlined(_line, _lineOutline));
        stack.Children.Add(Outlined(_next, _nextOutline));
        Content = _border = new Border
        {
            // 背景加深加实：蓝桌面上歌词也看得清，对比度拉满
            Background = new SolidColorBrush(Color.FromArgb(185, 4, 10, 22)),
            BorderBrush = new SolidColorBrush(Color.Parse("#3D5A86")), BorderThickness = new Thickness(1),
            Padding = new Thickness(24, 12), Child = stack,
        };
        Opened += (_, _) =>
        {
            ApplySize();
            var x = Store.Settings.ScreenLyricsX;
            var y = Store.Settings.ScreenLyricsY;
            if (x >= 0 && y >= 0) Position = new PixelPoint((int)x, (int)y);
            else
            {
                var screen = Screens.Primary;
                if (screen != null)
                {
                    var scale = RenderScaling;
                    Position = new PixelPoint(
                        screen.WorkingArea.X + (screen.WorkingArea.Width - (int)(Width * scale)) / 2,
                        screen.WorkingArea.Y + screen.WorkingArea.Height - (int)((Height + 30) * scale));
                }
            }
            ClampToScreen();
            if (Store.Settings.ScreenLyricsLocked) SetLocked(true);
            RefreshSong();
        };
        // 点击（不拖动）显示/隐藏调大小按钮；拖动超过阈值才移动窗口，触屏同样适用
        PointerPressed += (_, e) =>
        {
            Activity();
            if (_locked) return;
            if (e.Source is Button) return; // 工具栏按钮自己处理
            if (!e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) return;
            _pressArgs = e;
            _pressPoint = e.GetPosition(this);
            _dragging = false;
        };
        PointerMoved += (_, e) =>
        {
            if (_locked || _pressArgs == null || _dragging) return;
            if (!e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) return;
            var p = e.GetPosition(this);
            if (Math.Abs(p.X - _pressPoint.X) + Math.Abs(p.Y - _pressPoint.Y) < 8) return;
            _dragging = true;
            try { BeginMoveDrag(_pressArgs); } catch { }
        };
        PointerReleased += (_, e) =>
        {
            if (_locked || e.Source is Button) { _pressArgs = null; return; }
            var wasDrag = _dragging;
            _pressArgs = null;
            _dragging = false;
            if (!wasDrag) ToggleToolbar();
        };
        PositionChanged += (_, e) =>
        {
            if (_clamping) return;
            ClampToScreen();
            Store.Settings.ScreenLyricsX = Position.X;
            Store.Settings.ScreenLyricsY = Position.Y;
            Store.Save();
        };
        PointerWheelChanged += (_, e) =>
        {
            Activity();
            if (_locked) return;
            Zoom(e.Delta.Y > 0 ? 0.1 : -0.1);
            e.Handled = true;
        };
        var menu = new ContextMenu();
        var zoomInItem = new MenuItem { Header = "放大已读歌词" };
        zoomInItem.Click += (_, _) => Zoom(0.1);
        var zoomOutItem = new MenuItem { Header = "缩小已读歌词" };
        zoomOutItem.Click += (_, _) => Zoom(-0.1);
        var nextInItem = new MenuItem { Header = "放大未读歌词（最大与已读同大）" };
        nextInItem.Click += (_, _) => ZoomNext(0.05);
        var nextOutItem = new MenuItem { Header = "缩小未读歌词" };
        nextOutItem.Click += (_, _) => ZoomNext(-0.05);
        menu.Items.Add(zoomInItem);
        menu.Items.Add(zoomOutItem);
        menu.Items.Add(nextInItem);
        menu.Items.Add(nextOutItem);
        var resetItem = new MenuItem { Header = "重置位置（底部居中）" };
        resetItem.Click += (_, _) => ResetPosition();
        menu.Items.Add(resetItem);
        var lockItem = new MenuItem { Header = "锁定（点击穿透）" };
        lockItem.Click += (_, _) => SetLocked(true);
        var closeItem = new MenuItem { Header = "关闭屏幕歌词" };
        closeItem.Click += (_, _) => Close();
        menu.Items.Add(lockItem);
        menu.Items.Add(closeItem);
        ContextMenu = menu;
        UpdateLabels();
    }

    private double Scale => Math.Clamp(Store.Settings.ScreenLyricsScale, 0.6, 4.0);
    private double NextRatio => Math.Clamp(Store.Settings.ScreenLyricsNextRatio, 0.5, 1.0);
    private double LineFont => 30 * Scale;
    private double NextFont => LineFont * NextRatio; // 最大与已读同大

    private void ToggleToolbar()
    {
        _toolbarShown = !_toolbarShown;
        _toolbar.IsVisible = _toolbarShown;
        _measureKey = "";
        ApplySize();
        ClampToScreen();
        RefreshSong();
        if (_toolbarShown) RestartHideTimer();
        else _hideTimer?.Stop();
    }

    private void RestartHideTimer()
    {
        _hideTimer?.Stop();
        _hideTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(5) };
        _hideTimer.Tick += (_, _) =>
        {
            _hideTimer?.Stop();
            if (!_toolbarShown) return;
            _toolbarShown = false;
            _toolbar.IsVisible = false;
            _lastActivity = DateTime.UtcNow.AddSeconds(-5); // 工具栏收起后背景随即隐藏穿透
            _measureKey = "";
            ApplySize();
            ClampToScreen();
            RefreshSong();
        };
        _hideTimer.Start();
    }

    private void UpdateLabels()
    {
        _scaleLabel.Text = $"已读 {Scale * 100:0}%";
        _nextLabel.Text = $"未读 {NextRatio * 100:0}%";
    }

    public void Zoom(double delta)
    {
        Store.Settings.ScreenLyricsScale = Math.Clamp(Scale + delta, 0.6, 4.0);
        Store.Save();
        _measureKey = "";
        ApplySize();
        ClampToScreen();
        RefreshSong();
        UpdateLabels();
        _main.Toast($"屏幕歌词已读大小 {Store.Settings.ScreenLyricsScale * 100:0}%");
    }

    public void ZoomNext(double delta)
    {
        Store.Settings.ScreenLyricsNextRatio = Math.Clamp(NextRatio + delta, 0.5, 1.0);
        Store.Save();
        _measureKey = "";
        ApplySize();
        ClampToScreen();
        RefreshSong();
        UpdateLabels();
        _main.Toast(NextRatio >= 1.0
            ? "未读歌词已与已读同大（最大）"
            : $"未读歌词大小 {NextRatio * 100:0}%（最大与已读同大）");
    }

    /// 大小可调：字号与窗口一起缩放；宽度最大屏幕宽减左右边距，
    /// 高度按歌词实际换行撑高，长句不遮挡；最高占屏高 60%，绝不超屏。
    public void ApplySize()
    {
        _line.FontSize = LineFont;
        _next.FontSize = NextFont;
        var screen = Screens.ScreenFromWindow(this) ?? Screens.Primary;
        var maxW = 900 * Scale;
        var maxH = 260.0;
        if (screen != null)
        {
            var dipW = screen.WorkingArea.Width / screen.Scaling;
            var dipH = screen.WorkingArea.Height / screen.Scaling;
            maxW = Math.Min(maxW, Math.Max(320, dipW - EdgeMargin * 2));
            maxH = Math.Max(120, dipH * MaxScreenHeightRatio);
        }
        MinWidth = maxW;
        Width = maxW;
        MaxWidth = maxW;
        // 按当前文本实测换行高度（缓存键不变不重测，避免逐字刷新抖动）
        var key = $"{_line.Text}|{_next.Text}|{Scale:0.00}|{NextRatio:0.00}|{_toolbarShown}|{maxW:0}";
        if (key != _measureKey)
        {
            _measureKey = key;
            var innerW = Math.Max(200, maxW - 48);
            _line.Measure(new Size(innerW, double.PositiveInfinity));
            _next.Measure(new Size(innerW, double.PositiveInfinity));
            var need = _line.DesiredSize.Height + _next.DesiredSize.Height + 28
                + (_toolbarShown ? ToolbarHeight : 0);
            _desiredHeight = Math.Clamp(Math.Max(need, (LineFont + NextFont) * 1.35 + 36
                + (_toolbarShown ? ToolbarHeight : 0)), 96, maxH);
        }
        // 高度写死上下限：拖到屏幕边缘时系统想压缩窗口也压不动，避免压扁不可恢复
        MinHeight = _desiredHeight;
        Height = _desiredHeight;
        MaxHeight = _desiredHeight;
        UpdateLabels();
    }

    /// 拖动范围限制在屏幕工作区内，四边至少留 EdgeMargin 边距，拖不出上下边距。
    private void ClampToScreen()
    {
        if (_clamping) return;
        var screen = Screens.ScreenFromWindow(this) ?? Screens.Primary;
        if (screen == null) return;
        var wa = screen.WorkingArea;
        var rs = RenderScaling > 0 ? RenderScaling : screen.Scaling;
        var wPx = (int)Math.Ceiling(Width * rs);
        var hPx = (int)Math.Ceiling(Height * rs);
        var mPx = (int)Math.Ceiling(EdgeMargin * rs);
        var minX = wa.X + mPx;
        var maxX = Math.Max(minX, wa.X + wa.Width - wPx - mPx);
        var minY = wa.Y + mPx;
        var maxY = Math.Max(minY, wa.Y + wa.Height - hPx - mPx);
        var nx = Math.Clamp(Position.X, minX, maxX);
        var ny = Math.Clamp(Position.Y, minY, maxY);
        if (nx != Position.X || ny != Position.Y)
        {
            _clamping = true;
            try { Position = new PixelPoint(nx, ny); } finally { _clamping = false; }
        }
    }

    /// 恢复入口：位置回到底部居中、高度恢复正常，压扁/拖丢了也能救回。
    public void ResetPosition()
    {
        _measureKey = "";
        ApplySize();
        var screen = Screens.ScreenFromWindow(this) ?? Screens.Primary;
        if (screen != null)
        {
            var wa = screen.WorkingArea;
            var rs = RenderScaling > 0 ? RenderScaling : screen.Scaling;
            Position = new PixelPoint(
                wa.X + (wa.Width - (int)(Width * rs)) / 2,
                wa.Y + wa.Height - (int)((Height + 30) * rs));
        }
        ClampToScreen();
        Store.Settings.ScreenLyricsX = Position.X;
        Store.Settings.ScreenLyricsY = Position.Y;
        Store.Save();
        RefreshSong();
    }

    private void Activity()
    {
        _lastActivity = DateTime.UtcNow;
        if (_idleHidden) WakeFromIdle();
    }

    /// 5 秒未操作：隐藏背景边框并点击穿透，只留歌词文字浮在桌面。
    private void EnterIdle()
    {
        if (_idleHidden || _locked || _toolbarShown) return;
        _idleHidden = true;
        if (_border != null)
        {
            _border.Background = Brushes.Transparent;
            _border.BorderBrush = Brushes.Transparent;
        }
        SetClickThrough(true);
    }

    private void WakeFromIdle()
    {
        _idleHidden = false;
        _lastActivity = DateTime.UtcNow;
        if (_border != null)
        {
            _border.Background = new SolidColorBrush(Color.FromArgb(185, 4, 10, 22));
            _border.BorderBrush = new SolidColorBrush(Color.Parse("#3D5A86"));
        }
        if (!_locked) SetClickThrough(false);
    }

    private void SetClickThrough(bool through)
    {
        try
        {
            var handle = TryGetPlatformHandle()?.Handle ?? IntPtr.Zero;
            if (handle == IntPtr.Zero) return;
            const int GWL_EXSTYLE = -20;
            const int WS_EX_TRANSPARENT = 0x20;
            const int WS_EX_LAYERED = 0x80000;
            var style = GetWindowLong(handle, GWL_EXSTYLE);
            style = through
                ? style | WS_EX_TRANSPARENT | WS_EX_LAYERED
                : style & ~WS_EX_TRANSPARENT;
            SetWindowLong(handle, GWL_EXSTYLE, style);
        }
        catch { }
    }

    /// 穿透状态下轮询鼠标：点击位置落在文字本身外扩 10% 范围内，
    /// 才判定点中悬浮歌词并唤醒；点文字外直接穿透到下层窗口。
    private void PollIdleClick()
    {
        if (!_idleHidden) return;
        try
        {
            var down = (GetAsyncKeyState(0x01) & 0x8000) != 0;
            var clicked = down && !_mouseWasDown;
            _mouseWasDown = down;
            if (!clicked || !GetCursorPos(out var pt)) return;
            var rs = RenderScaling > 0 ? RenderScaling : 1;
            var local = new Point((pt.X - Position.X) / rs, (pt.Y - Position.Y) / rs);
            foreach (var tb in new[] { _line, _next })
            {
                if (string.IsNullOrEmpty(tb.Text) && (tb.Inlines?.Count ?? 0) == 0) continue;
                var origin = tb.TranslatePoint(new Point(0, 0), this);
                if (origin == null) continue;
                var w = tb.Bounds.Width; var h = tb.Bounds.Height;
                if (w <= 0 || h <= 0) continue;
                var rect = new Rect(origin.Value.X - w * 0.10, origin.Value.Y - h * 0.10,
                    w * 1.20, h * 1.20); // 文字本身外扩 10% 判定范围
                if (rect.Contains(local))
                {
                    WakeFromIdle();
                    if (!_toolbarShown) ToggleToolbar();
                    return;
                }
            }
        }
        catch { }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int X; public int Y; }
    [DllImport("user32.dll")]
    private static extern bool GetCursorPos(out POINT lpPoint);
    [DllImport("user32.dll")]
    private static extern short GetAsyncKeyState(int vKey);

    private void SetLocked(bool locked)
    {
        _locked = locked;
        Store.Settings.ScreenLyricsLocked = locked;
        Store.Save();
        if (locked && _toolbarShown) ToggleToolbar();
        try
        {
            var handle = TryGetPlatformHandle()?.Handle ?? IntPtr.Zero;
            if (handle != IntPtr.Zero)
            {
                const int GWL_EXSTYLE = -20;
                const int WS_EX_TRANSPARENT = 0x20;
                const int WS_EX_LAYERED = 0x80000;
                var style = GetWindowLong(handle, GWL_EXSTYLE);
                style = locked
                    ? style | WS_EX_TRANSPARENT | WS_EX_LAYERED
                    : style & ~WS_EX_TRANSPARENT;
                SetWindowLong(handle, GWL_EXSTYLE, style);
            }
        }
        catch { }
        if (!locked && _idleHidden) WakeFromIdle();
        if (locked) _main.Toast("屏幕歌词已锁定，在设置里关闭再打开可解锁");
    }

    [DllImport("user32.dll")]
    private static extern int GetWindowLong(IntPtr hWnd, int nIndex);
    [DllImport("user32.dll")]
    private static extern int SetWindowLong(IntPtr hWnd, int nIndex, int dwNewLong);

    // 悬浮歌词专用高对比扫过：未读近白、已读亮蓝，蓝桌面上也看得清
    private static Color SweepColor(double cp)
    {
        var t = Math.Clamp(cp, 0, 1);
        var a = Color.Parse("#EAF2FF");
        var b = Color.Parse("#2FB9FF");
        return Color.FromRgb(
            (byte)(a.R + (b.R - a.R) * t),
            (byte)(a.G + (b.G - a.G) * t),
            (byte)(a.B + (b.B - a.B) * t));
    }

    public void RefreshSong() => Tick(_main.PositionSec, _main.CurrentLyrics,
        _main.CurrentLyricIndex, _main.OffsetSec);

    public void Tick(double pos, List<LyricLine> lyrics, int index, double offset)
    {
        PollIdleClick();
        if (!_idleHidden && !_locked && !_toolbarShown &&
            (DateTime.UtcNow - _lastActivity).TotalSeconds >= 5)
            EnterIdle();
        _line.FontSize = LineFont;
        _next.FontSize = NextFont;
        var song = _main.CurrentSong;
        string lineText, nextText;
        if (song == null)
        {
            lineText = "KL MUSIC";
            nextText = "播放歌曲后这里显示歌词 · 点击调大小";
        }
        else if (lyrics.Count == 0 || index < 0)
        {
            lineText = $"{song.Title} · {song.Artist}";
            nextText = lyrics.Count == 0 ? "正在加载歌词…" : "";
        }
        else
        {
            lineText = lyrics[index].Text;
            nextText = index + 1 < lyrics.Count ? lyrics[index + 1].Text : "";
        }
        // 文本变化才重测高度：长句撑高不遮挡，逐字刷新不抖
        if (_next.Text != nextText) _next.Text = nextText;
        // 描边层与正文同步文字/字号
        foreach (var o in _lineOutline) { o.Text = lineText; o.FontSize = LineFont; }
        foreach (var o in _nextOutline) { o.Text = nextText; o.FontSize = NextFont; o.FontWeight = FontWeight.SemiBold; }
        var textKey = lineText + "|" + nextText;
        if (!_measureKey.StartsWith(textKey + "|", StringComparison.Ordinal))
        {
            _line.Inlines?.Clear();
            _line.Text = lineText;
            _measureKey = "";
            ApplySize();
            _measureKey = textKey + "|" + _measureKey;
        }
        // 自愈：若系统仍把窗口压扁/拖出边距，立刻恢复高度并钳回屏幕内
        if (Math.Abs(Bounds.Height - _desiredHeight) > 1) ApplySize();
        ClampToScreen();
        if (song == null || lyrics.Count == 0 || index < 0)
        {
            _line.Inlines?.Clear();
            _line.Text = lineText;
            _line.Foreground = new SolidColorBrush(Color.Parse("#EAF2FF"));
            return;
        }
        var line = lyrics[index];
        var now = pos + offset;
        _line.Inlines?.Clear();
        _line.Text = "";
        var end = index + 1 < lyrics.Count ? lyrics[index + 1].Time : line.Time + 5;
        var p = WordTimer.LineProgress(now, line.Time, end);
        var spans = WordTimer.CharSpans(line.Text);
        for (var c = 0; c < line.Text.Length; c++)
        {
            var (cs, ce) = spans[c];
            var cp = ce > cs ? (p - cs) / (ce - cs) : (p >= ce ? 1 : 0);
            _line.Inlines!.Add(new Avalonia.Controls.Documents.Run(line.Text[c].ToString())
            {
                Foreground = new SolidColorBrush(SweepColor(cp)),
                FontSize = LineFont, FontWeight = FontWeight.Bold,
            });
        }
    }
}


/// 全屏歌词模式：方正深色大字，逐字扫过，Esc 退出。
public sealed class FullscreenLyricsWindow : Window
{
    private readonly MainWindow _main;
    private ContentControl _host = new();
    private int _lastIndex = -999;
    private Button? _playBtn;
    private Border? _progFill;
    private Border? _progTrack;
    private TextBlock? _progTime;
    private DateTime _lastPaint;

    public FullscreenLyricsWindow(MainWindow main)
    {
        _main = main;
        Title = "全屏歌词";
        WindowState = WindowState.FullScreen;
        if (Environment.GetEnvironmentVariable("KL_TEST_FULLSCREEN_DEMO") == "1")
        { Width = 1920; Height = 1080; }
        SystemDecorations = SystemDecorations.None;
        Background = T.B(T.SplashBg);
        FontFamily = T.Font;
        Content = Build();
        KeyDown += (_, e) =>
        {
            if (e.Key == Key.Escape) Close();
            else if (e.Key == Key.Space) _main.TogglePlayExternal();
            else if (e.Key == Key.Right) _main.NextExternal();
            else if (e.Key == Key.Left) _main.PrevExternal();
        };
        PointerPressed += (_, e) =>
        {
            // 快速连点 A-/A+ 等按钮曾被双击关闭误判成闪退：按钮/输入框上不关
            if (e.ClickCount != 2) return;
            for (var c = e.Source as Control; c != null; c = c.Parent as Control)
                if (c is Button or TextBox or Slider) return;
            Close();
        };
        SizeChanged += (_, _) => RefreshLyricsDebounced();
    }

    private string _sideTab = "queue";
    private List<Song> _sideSongs = new();
    private string _sideTitle = "播放队列";

    private Control Build()
    {
        // 左侧歌词约 3/4，右侧歌单/搜索约 1/4
        var root = new Grid { ColumnDefinitions = new ColumnDefinitions("3*,1*") };

        var left = new Grid { RowDefinitions = new RowDefinitions("Auto,*,Auto,Auto") };
        var song = _main.CurrentSong;
        var head = new StackPanel { Spacing = 4, Margin = new Thickness(48, 36, 24, 0) };
        head.Children.Add(T.Text_(song?.Title ?? "KL MUSIC", 34, T.Text, FontWeight.Bold));
        head.Children.Add(T.Text_(song?.Artist ?? "", 17, T.Text2));
        Grid.SetRow(head, 0);
        left.Children.Add(head);

        _host = new ContentControl
        {
            Content = _main.BuildLyricStack(big: true, Bounds.Height > 0 ? Bounds.Height - 280 : 620),
            VerticalAlignment = VerticalAlignment.Center,
            HorizontalAlignment = HorizontalAlignment.Stretch,
        };
        // 不用 ScrollViewer：栈高按歌词区算好，ScrollViewer 会顶对齐+裁剪下方行。
        // Border 占满歌词区、内容严格垂直居中，当前行在正中间。
        var scroll = new Border
        {
            Child = _host, Margin = new Thickness(48, 20, 24, 20),
            VerticalAlignment = VerticalAlignment.Stretch,
        };
        Grid.SetRow(scroll, 1);
        left.Children.Add(scroll);

        var foot = new StackPanel
        {
            Orientation = Orientation.Horizontal, Spacing = 10,
            HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 0, 0, 20),
        };
        var prev = T.Btn("上一首", height: 44);
        prev.Click += (_, _) => _main.PrevExternal();
        var play = T.Btn(_main.IsPlayingNow ? "❚❚ 暂停" : "▶ 播放", primary: true, height: 44);
        _playBtn = play;
        // LibVLC IsPlaying 有延迟，点击后立刻读会读到旧状态导致显示反了：
        // 先按意图翻转，之后 Tick 每 50ms 用真实状态校正同步
        play.Click += (_, _) =>
        {
            var was = _main.IsPlayingNow;
            _main.TogglePlayExternal();
            play.Content = was ? "▶ 播放" : "❚❚ 暂停";
        };
        var next = T.Btn("下一首", height: 44);
        next.Click += (_, _) => _main.NextExternal();
        var exit = T.Btn("退出全屏 (Esc)", height: 44);
        exit.Click += (_, _) => Close();
        var zoomOut = T.Btn("A-", height: 44);
        zoomOut.Click += (_, _) => _main.ZoomLyrics(-0.1);
        var zoomIn = T.Btn("A+", height: 44);
        zoomIn.Click += (_, _) => _main.ZoomLyrics(0.1);
        foot.Children.Add(prev); foot.Children.Add(play);
        foot.Children.Add(next); foot.Children.Add(zoomOut);
        foot.Children.Add(zoomIn); foot.Children.Add(exit);
        // 方正粗进度条：8px 方角轨道 + 蓝色填充，点击/拖动跳转
        _progFill = new Border { Background = T.B(T.Accent), Height = 8, HorizontalAlignment = HorizontalAlignment.Left, Width = 0 };
        _progTrack = new Border
        {
            Background = T.B(T.Panel3), Height = 8, CornerRadius = new CornerRadius(0),
            Margin = new Thickness(48, 6, 24, 2), Cursor = new Cursor(StandardCursorType.Hand),
            Child = _progFill,
        };
        void SeekAt(Avalonia.Input.PointerEventArgs e)
        {
            var pt = e.GetPosition(_progTrack);
            if (_progTrack.Bounds.Width > 0)
                _main.SeekExternal(pt.X / _progTrack.Bounds.Width);
        }
        _progTrack.PointerPressed += (_, e) => SeekAt(e);
        _progTrack.PointerMoved += (_, e) =>
        {
            if (e.GetCurrentPoint(_progTrack).Properties.IsLeftButtonPressed) SeekAt(e);
        };
        _progTime = T.Text_("", 13, T.Text2, mono: true);
        _progTime.Margin = new Thickness(48, 0, 24, 8);
        var progStack = new StackPanel { Spacing = 2 };
        progStack.Children.Add(_progTrack);
        progStack.Children.Add(_progTime);
        Grid.SetRow(progStack, 2);
        left.Children.Add(progStack);
        // 底栏常驻：独立一行 + 背景分隔，歌词再长也不会被顶掉/遮住
        var footBar = new Border
        {
            Background = T.B(T.Panel), BorderBrush = T.B(T.LineSoft),
            BorderThickness = new Thickness(0, 1, 0, 0),
            Padding = new Thickness(0, 10, 0, 0), Child = foot,
        };
        Grid.SetRow(footBar, 3);
        left.Children.Add(footBar);
        Grid.SetColumn(left, 0);
        root.Children.Add(left);

        var side = BuildSidePanel();
        Grid.SetColumn(side, 1);
        root.Children.Add(side);
        return root;
    }

    private Control BuildSidePanel()
    {
        var panel = new Border
        {
            Background = T.B(T.Panel), BorderBrush = T.B(T.LineSoft),
            BorderThickness = new Thickness(1, 0, 0, 0), Padding = new Thickness(16, 24),
        };
        // 列表行占满剩余高度（*），下方不再大片空白
        var grid = new Grid { RowDefinitions = new RowDefinitions("Auto,Auto,Auto,*") };
        var tabs = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 0, Margin = new Thickness(0, 0, 0, 12) };
        foreach (var (key, label) in new[] { ("queue", "歌单"), ("search", "搜索音乐") })
        {
            var b = T.Btn(label, primary: _sideTab == key, height: 40);
            var captured = key;
            b.Click += (_, _) => { _sideTab = captured; Content = Build(); };
            tabs.Children.Add(b);
        }
        Grid.SetRow(tabs, 0);
        grid.Children.Add(tabs);

        var topStack = new StackPanel { Spacing = 12, Margin = new Thickness(0, 0, 0, 12) };
        if (_sideTab == "search")
        {
            var box = T.Input("搜索歌曲、歌手");
            var btn = T.Btn("搜索", primary: true, height: 42);
            async void DoSearch()
            {
                btn.IsEnabled = false;
                try
                {
                    _sideSongs = await _main.SearchExternal(box.Text ?? "");
                    _sideTitle = $"搜索结果 · {_sideSongs.Count} 首";
                }
                catch { _sideSongs = new(); _sideTitle = "搜索失败"; }
                Content = Build();
            }
            btn.Click += (_, _) => DoSearch();
            box.KeyDown += (_, e) => { if (e.Key == Key.Enter) DoSearch(); };
            _main.AttachSearchPopup(box, kw => { box.Text = kw; DoSearch(); return Task.CompletedTask; });
            topStack.Children.Add(box);
            topStack.Children.Add(btn);
        }
        else
        {
            var plStack = new StackPanel { Spacing = 8 };
            foreach (var pl in _main.AllPlaylists.Take(8))
            {
                var b = T.Btn($"{pl.Name}（{pl.Songs.Count}）", height: 38);
                b.HorizontalAlignment = HorizontalAlignment.Stretch;
                var captured = pl;
                b.Click += (_, _) =>
                {
                    _sideSongs = captured.Songs;
                    _sideTitle = captured.Name;
                    Content = Build();
                };
                plStack.Children.Add(b);
            }
            topStack.Children.Add(new ScrollViewer
            {
                Content = plStack, MaxHeight = 320,
                HorizontalScrollBarVisibility = Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled,
            });
            if (_sideSongs.Count == 0)
            {
                _sideSongs = _main.QueueSongs;
                _sideTitle = "播放队列";
            }
        }
        Grid.SetRow(topStack, 1);
        grid.Children.Add(topStack);

        var title = T.Text_(_sideTitle, 15, T.Text, FontWeight.SemiBold);
        title.Margin = new Thickness(0, 0, 0, 8);
        Grid.SetRow(title, 2);
        grid.Children.Add(title);

        var list = new StackPanel { Spacing = 2 };
        if (_sideSongs.Count == 0)
            list.Children.Add(T.Text_(_sideTab == "search" ? "输入关键词搜索" : "暂无歌曲", 13, T.Text2));
        for (var i = 0; i < _sideSongs.Count; i++)
        {
            var s = _sideSongs[i];
            var idx = i;
            var isCurrent = _main.CurrentSong?.Key == s.Key;
            var rowGrid = new Grid { ColumnDefinitions = new ColumnDefinitions("44,*") };
            var thumb = _main.CoverThumb(s, 40);
            Grid.SetColumn(thumb, 0); rowGrid.Children.Add(thumb);
            var rowText = new StackPanel
            {
                Spacing = 1, Margin = new Thickness(10, 0, 0, 0),
                VerticalAlignment = VerticalAlignment.Center,
                Children =
                {
                    T.Text_(s.Title, 14, isCurrent ? T.Accent2 : T.Text, isCurrent ? FontWeight.SemiBold : FontWeight.Normal),
                    T.Text_($"{s.Artist} · {s.DurationText}", 12, T.Text2),
                },
            };
            Grid.SetColumn(rowText, 1); rowGrid.Children.Add(rowText);
            var row = new Border
            {
                Background = isCurrent ? T.B(T.RowCurrent) : Brushes.Transparent,
                Padding = new Thickness(10, 8), Cursor = new Cursor(StandardCursorType.Hand),
                Child = rowGrid,
            };
            var context = _sideSongs;
            row.PointerPressed += (_, _) => _main.PlayFromList(context, idx);
            list.Children.Add(row);
        }
        var listScroll = new ScrollViewer
        {
            Content = list, VerticalAlignment = VerticalAlignment.Stretch,
            HorizontalScrollBarVisibility = Avalonia.Controls.Primitives.ScrollBarVisibility.Disabled,
        };
        Grid.SetRow(listScroll, 3);
        grid.Children.Add(listScroll);
        panel.Child = grid;
        return panel;
    }
    public void RefreshSong()
    {
        _lastIndex = -999;
        Content = Build();
    }

    private DispatcherTimer? _zoomTimer;
    /// 缩放/尺寸变化防抖：短时间快速连点只合并重建一次歌词栈，
    /// 不整窗重建、不闪退全屏组件。
    public void RefreshLyricsDebounced()
    {
        _zoomTimer?.Stop();
        _zoomTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(150) };
        _zoomTimer.Tick += (_, _) =>
        {
            _zoomTimer?.Stop();
            try { _host.Content = _main.BuildLyricStack(big: true, Bounds.Height > 0 ? Bounds.Height - 280 : 620); } catch { }
        };
        _zoomTimer.Start();
    }

    public void Tick(double pos, List<LyricLine> lyrics, int index, double offset)
    {
        if (_playBtn != null)
            _playBtn.Content = _main.IsPlayingNow ? "❚❚ 暂停" : "▶ 播放";
        if (_progTrack != null && _progFill != null)
        {
            var len = _main.LengthSecExternal;
            var frac = len > 0 ? Math.Clamp(pos / len, 0, 1) : 0;
            _progFill.Width = _progTrack.Bounds.Width * frac;
            if (_progTime != null)
                _progTime.Text = $"{(int)pos / 60}:{(int)pos % 60:00} / {(int)len / 60}:{(int)len % 60:00}";
        }
        if (index != _lastIndex ||
            (DateTime.UtcNow - _lastPaint).TotalMilliseconds >= 50)
        {
            _lastIndex = index;
            _lastPaint = DateTime.UtcNow;
            try { _host.Content = _main.BuildLyricStack(big: true, Bounds.Height > 0 ? Bounds.Height - 280 : 620); } catch { }
        }
    }
}
