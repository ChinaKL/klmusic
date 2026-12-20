using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform;

namespace KLMusic.Desktop;

/// 方正硬朗高级感：深炭底、直角、细线、克制蓝、金属灰文字。无模糊、无圆角胶囊。
public static class T
{
    public static bool Light { get; private set; }
    public static Color Bg { get; private set; }
    public static Color Panel { get; private set; }
    public static Color Panel2 { get; private set; }
    public static Color Panel3 { get; private set; }
    public static Color Rail { get; private set; }
    public static Color Line { get; private set; }
    public static Color LineSoft { get; private set; }
    public static Color Text { get; private set; }
    public static Color Text2 { get; private set; }
    public static Color Text3 { get; private set; }
    public static Color Accent { get; private set; } = Color.Parse("#2F7CF6");
    public static Color Accent2 { get; private set; } = Color.Parse("#38B6E8");
    public static Color Gold { get; private set; } = Color.Parse("#C9A86A");
    public static Color Danger { get; private set; } = Color.Parse("#E5484D");
    public static Color Ok { get; private set; } = Color.Parse("#3FB68B");
    public static Color RowCurrent { get; private set; }
    public static Color LyricDim { get; private set; }
    public static Color SplashBg { get; private set; }
    public static Color DangerBg { get; private set; }
    public static Color DangerLine { get; private set; }
    public static Color CoverA { get; private set; }
    public static Color CoverB { get; private set; }
    public static Color CoverFg { get; private set; }
    static T() => Apply(true); // 默认白色
    public static void Apply(bool light)
    {
        Light = light;
        if (light)
        {
            Bg = Color.Parse("#F4F7FC"); Panel = Color.Parse("#FFFFFF");
            Panel2 = Color.Parse("#EAF1FB"); Panel3 = Color.Parse("#DCE8F8");
            Rail = Color.Parse("#FFFFFF"); Line = Color.Parse("#C9D6EA");
            LineSoft = Color.Parse("#DCE6F4"); Text = Color.Parse("#16233A");
            Text2 = Color.Parse("#4A5B76"); Text3 = Color.Parse("#8494AC");
            Accent2 = Color.Parse("#0E7FD6"); Gold = Color.Parse("#9A7B3F");
            RowCurrent = Color.Parse("#DCEBFF"); LyricDim = Color.Parse("#8CA0BC");
            SplashBg = Color.Parse("#EEF4FF"); DangerBg = Color.Parse("#FDECEC");
            DangerLine = Color.Parse("#F3C2C4"); CoverA = Color.Parse("#BFD9F7");
            CoverB = Color.Parse("#E3EFFD"); CoverFg = Color.Parse("#2F7CF6");
        }
        else
        {
            Bg = Color.Parse("#0B0E13"); Panel = Color.Parse("#12161E");
            Panel2 = Color.Parse("#171C26"); Panel3 = Color.Parse("#1D2431");
            Rail = Color.Parse("#0E1219"); Line = Color.Parse("#242C3B");
            LineSoft = Color.Parse("#1B222F"); Text = Color.Parse("#E8ECF3");
            Text2 = Color.Parse("#9AA6B8"); Text3 = Color.Parse("#5F6B7E");
            Accent2 = Color.Parse("#38B6E8"); Gold = Color.Parse("#C9A86A");
            RowCurrent = Color.Parse("#14203A"); LyricDim = Color.Parse("#7E8CA3");
            SplashBg = Color.Parse("#07090D"); DangerBg = Color.Parse("#2A1418");
            DangerLine = Color.Parse("#4A2028"); CoverA = Color.Parse("#16324F");
            CoverB = Color.Parse("#0E1A2B"); CoverFg = Color.Parse("#7FB2E8");
        }
    }

    public static SolidColorBrush B(Color c) => new(c);
    /// 逐字丝滑高亮：字内进度连续插值，像进度条扫过
    public static Color LyricSweep(double charProgress)
    {
        var t = Math.Clamp(charProgress, 0, 1);
        var a = LyricDim; var b = Accent2;
        return Color.FromRgb(
            (byte)(a.R + (b.R - a.R) * t),
            (byte)(a.G + (b.G - a.G) * t),
            (byte)(a.B + (b.B - a.B) * t));
    }
    public static readonly FontFamily Font = new("Microsoft YaHei UI, Segoe UI Symbol, Segoe UI, sans-serif");
    public static readonly FontFamily FontMono = new("Consolas, Microsoft YaHei UI, monospace");

    public static TextBlock Text_(string s, double size = 14, Color? color = null,
        FontWeight weight = FontWeight.Normal, bool mono = false) => new()
    {
        Text = s, FontSize = size, Foreground = B(color ?? Text),
        FontFamily = mono ? FontMono : Font, FontWeight = weight,
        TextTrimming = TextTrimming.CharacterEllipsis,
    };

    // Fluent 主题悬停/按下会把高亮按钮刷成灰色：手动接管三态颜色，
    // 悬停只加亮、按下压暗，触屏按下同样有反馈，绝不灰掉。
    private static Color Mix(Color a, Color b, double t) => Color.FromRgb(
        (byte)(a.R + (b.R - a.R) * t), (byte)(a.G + (b.G - a.G) * t),
        (byte)(a.B + (b.B - a.B) * t));

    private static void KeepButtonColors(Button b, Color normal, Color hover, Color pressed, Color fg)
    {
        void Set(Color c) { b.Background = B(c); b.Foreground = B(fg); }
        Set(normal);
        b.PointerEntered += (_, _) => Set(hover);
        b.PointerExited += (_, _) => Set(normal);
        b.PointerPressed += (_, _) => Set(pressed);
        b.PointerReleased += (_, _) => Set(b.IsPointerOver ? hover : normal);
    }

    /// 动态切换高亮/普通态（登录页签、主题按钮等），悬停仍不灰。
    public static void SetPrimary(Button b, bool primary)
    {
        if (primary)
        {
            b.BorderBrush = B(Accent);
            KeepButtonColors(b, Accent, Mix(Accent, Colors.White, 0.18),
                Mix(Accent, Colors.Black, 0.15), Colors.White);
        }
        else
        {
            b.BorderBrush = B(Line);
            KeepButtonColors(b, Panel2, Panel3, Mix(Panel3, Accent, 0.18), Text);
        }
    }

    public static Button Btn(string label, bool primary = false, bool danger = false, double height = 38)
    {
        var b = new Button
        {
            Content = label, Height = Math.Max(height, 40), CornerRadius = new CornerRadius(0),
            Padding = new Thickness(18, 0), FontFamily = Font, FontSize = 14,
            HorizontalContentAlignment = HorizontalAlignment.Center,
            VerticalContentAlignment = VerticalAlignment.Center,
            BorderThickness = new Thickness(1),
            // 不抢焦点：点按钮不再触发 ScrollViewer 把页面拉到最顶/乱滚
            Focusable = false,
        };
        if (primary)
        {
            b.BorderBrush = B(Accent);
            KeepButtonColors(b, Accent, Mix(Accent, Colors.White, 0.18),
                Mix(Accent, Colors.Black, 0.15), Colors.White);
        }
        else if (danger)
        {
            b.BorderBrush = B(DangerLine);
            KeepButtonColors(b, DangerBg, Mix(DangerBg, Danger, 0.15),
                Mix(DangerBg, Danger, 0.28), Danger);
        }
        else
        {
            b.BorderBrush = B(Line);
            KeepButtonColors(b, Panel2, Panel3, Mix(Panel3, Accent, 0.18), Text);
        }
        return b;
    }

    public static Button IconBtn(string glyph, double size = 40, double font = 17, string? tip = null, double height = 0)
    {
        var b = new Button
        {
            Content = glyph, Width = size, Height = height > 0 ? height : size, CornerRadius = new CornerRadius(0),
            BorderThickness = new Thickness(0), FontFamily = Font, FontSize = font,
            HorizontalContentAlignment = HorizontalAlignment.Center,
            VerticalContentAlignment = VerticalAlignment.Center,
            Padding = new Thickness(0), Focusable = false,
        };
        KeepButtonColors(b, Colors.Transparent, Panel2, Panel3, Text2);
        if (tip != null) ToolTip.SetTip(b, tip);
        return b;
    }

    public static TextBox Input(string placeholder, bool password = false)
    {
        var t = new TextBox
        {
            Watermark = placeholder, Height = 42, CornerRadius = new CornerRadius(0),
            Background = B(Panel), Foreground = B(Text), BorderBrush = B(Line),
            BorderThickness = new Thickness(1), FontFamily = Font, FontSize = 14,
            Padding = new Thickness(12, 0), VerticalContentAlignment = VerticalAlignment.Center,
        };
        if (password) t.PasswordChar = '●';
        return t;
    }

    public static Border Card(Control child, Thickness? padding = null) => new()
    {
        Background = B(Panel), BorderBrush = B(LineSoft), BorderThickness = new Thickness(1),
        CornerRadius = new CornerRadius(0), Padding = padding ?? new Thickness(16),
        Child = child,
    };

    public static Border HLine() => new()
    {
        Height = 1, Background = B(LineSoft), HorizontalAlignment = HorizontalAlignment.Stretch,
    };

    private static Bitmap? _appIcon;
    /// 新版应用图标（深蓝声波+播放键），启动页/登录页/侧栏共用
    public static Image AppIcon(double size)
    {
        _appIcon ??= new Bitmap(AssetLoader.Open(new Uri("avares://KLMusic/Assets/klmusic.png")));
        return new Image { Source = _appIcon, Width = size, Height = size, Stretch = Stretch.Uniform };
    }
    public static WindowIcon AppWindowIcon()
    {
        _appIcon ??= new Bitmap(AssetLoader.Open(new Uri("avares://KLMusic/Assets/klmusic.png")));
        return new WindowIcon(_appIcon);
    }

    /// 方形封面占位：深蓝渐变块 + KL 字标（无封面时）
    public static Border CoverPlaceholder(double size, string title = "")
    {
        var grid = new Grid();
        grid.Children.Add(new Border
        {
            Background = new LinearGradientBrush
            {
                StartPoint = new RelativePoint(0, 0, RelativeUnit.Relative),
                EndPoint = new RelativePoint(1, 1, RelativeUnit.Relative),
                GradientStops =
                {
                    new GradientStop(CoverA, 0),
                    new GradientStop(CoverB, 1),
                },
            },
        });
        grid.Children.Add(new TextBlock
        {
            Text = string.IsNullOrEmpty(title) ? "KL" : title[..1],
            FontSize = size * 0.36, FontWeight = FontWeight.Bold, FontFamily = Font,
            Foreground = B(CoverFg),
            HorizontalAlignment = HorizontalAlignment.Center,
            VerticalAlignment = VerticalAlignment.Center,
        });
        return new Border
        {
            Width = size, Height = size, CornerRadius = new CornerRadius(0),
            BorderBrush = B(Line), BorderThickness = new Thickness(1),
            Child = grid, ClipToBounds = true,
        };
    }
}
