namespace KLMusic.Desktop;

// 开源版不包含官方 AppKey。自建服务端时通过环境变量 KL_APP_KEY 注入，
// 或在本地把这里改成你自己的值（不要提交到公开仓库）。
internal static class AppKeyProvider
{
    public static string Key =>
        Environment.GetEnvironmentVariable("KL_APP_KEY") ?? "";
}
