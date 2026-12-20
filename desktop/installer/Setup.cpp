// KL Music 小安装包 1.0.21：只含下载器，远程拉主程序整包安装。
// 默认装 D 盘；无 D 按顺序找其他非 C 固定盘；都没有（单分区）装 C 盘。
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <windowsx.h>
#include <winhttp.h>
#include <bcrypt.h>
#include <shlobj.h>
#include <shellapi.h>
#include <commctrl.h>
#include <objbase.h>
#include <string>
#include <vector>
#include <thread>
#include <atomic>
#include <algorithm>
#include <mutex>
#include <set>
#include <cstdio>
#pragma comment(lib, "winhttp.lib")
#pragma comment(lib, "bcrypt.lib")
#pragma comment(lib, "shell32.lib")
#pragma comment(lib, "ole32.lib")

static const wchar_t* kVersion = L"1.0.21";
static const char* kFallbackUrl = "https://klmusic.example.com/apk/KLMusic-Desktop-1.0.21.zip";
static const char* kFallbackSha = "ec1d09924e44f1ae89971535eefd176c86672a5953da84ab395d6f4ab03d3efc";
static const char* kMirrors[] = {
    "https://klmusic.example.com/apk/",
    "https://mirror1.example.com/apk/",
    "https://mirror3.example.com/apk/",
    "https://mirror4.example.com/apk/",
    "https://mirror2.example.com/apk/",
    "https://mirror5.example.com/apk/",
    // Silly 明文 HTTP：ParseUrl 按 scheme 决定是否加 WINHTTP_FLAG_SECURE，
    // 文件有 SHA-256 校验兜底，探活不过自动排除。
    "http://mirror6.example.com/apk/",
};

static HWND g_hwnd, g_edit, g_btn, g_prog, g_status;
static std::atomic<long long> g_done{0};
static long long g_total = 0;
static std::atomic<bool> g_busy{false};
static long long g_startBytes = 0;
static DWORD g_startTick = 0;


// ---- KLUI 样式：浅蓝灰底 + 白色圆角卡 + 蓝渐变（#2f7bff -> #19a7c2）----
static HFONT g_fontTitle, g_fontSub, g_fontBody, g_fontBtn;
static HBRUSH g_brBg, g_brCard, g_brEdit;
static void FillRound(HDC dc, RECT r, int rad, COLORREF col) {
    HBRUSH b = CreateSolidBrush(col); HPEN pen = CreatePen(PS_SOLID, 1, col);
    HGDIOBJ ob = SelectObject(dc, b), op = SelectObject(dc, pen);
    RoundRect(dc, r.left, r.top, r.right, r.bottom, rad, rad);
    SelectObject(dc, ob); SelectObject(dc, op); DeleteObject(b); DeleteObject(pen);
}
static void FillGradient(HDC dc, RECT r, int rad) {
    // 横向蓝渐变，逐条填充后用圆角路径裁剪
    HRGN clip = CreateRoundRectRgn(r.left, r.top, r.right + 1, r.bottom + 1, rad, rad);
    SelectClipRgn(dc, clip);
    int w = std::max(1, (int)(r.right - r.left));
    for (int x = r.left; x < r.right; x++) {
        double t = (double)(x - r.left) / w;
        COLORREF col = RGB((int)(0x2f + (0x19 - 0x2f) * t),
                           (int)(0x7b + (0xa7 - 0x7b) * t),
                           (int)(0xff + (0xc2 - 0xff) * t));
        HBRUSH b = CreateSolidBrush(col);
        RECT strip{x, r.top, x + 1, r.bottom};
        FillRect(dc, &strip, b); DeleteObject(b);
    }
    SelectClipRgn(dc, nullptr); DeleteObject(clip);
}

static std::wstring DefaultInstallDir() {
    // D 优先，其次 E..Z 顺序的非 C 固定盘，最后 C（单分区）
    auto usable = [](wchar_t d) {
        wchar_t root[4] = {d, L':', L'\\', 0};
        return GetDriveTypeW(root) == DRIVE_FIXED;
    };
    if (usable(L'D')) return L"D:\\KL Music";
    for (wchar_t d = L'E'; d <= L'Z'; d++)
        if (usable(d)) return std::wstring(1, d) + L":\\KL Music";
    return L"C:\\KL Music";
}

static double g_scale = 1.0; // DPI 缩放：150% 下不再被系统拉伸发糊歪斜
static int S(int v) { return (int)(v * g_scale + 0.5); }
static void SetStatus(const std::wstring& s) {
    if (!g_status) return;
    SetWindowTextW(g_status, s.c_str());
    // 透明底静态文本换字不擦旧字会重叠：强制擦除重绘
    RedrawWindow(g_status, nullptr, nullptr,
                 RDW_INVALIDATE | RDW_ERASE | RDW_UPDATENOW);
}

// ---- WinHTTP helpers ----
struct Url { std::wstring host, path; INTERNET_PORT port = 443; bool https = true; };
static bool ParseUrl(const std::string& u, Url& out) {
    std::wstring w(u.begin(), u.end());
    URL_COMPONENTSW c{}; c.dwStructSize = sizeof(c);
    wchar_t host[512]{}, path[2048]{}, extra[2048]{};
    c.lpszHostName = host; c.dwHostNameLength = 512;
    c.lpszUrlPath = path; c.dwUrlPathLength = 2048;
    c.lpszExtraInfo = extra; c.dwExtraInfoLength = 2048;
    if (!WinHttpCrackUrl(w.c_str(), 0, 0, &c)) return false;
    out.host = host; out.path = std::wstring(path) + extra; out.port = c.nPort;
    out.https = c.nScheme == INTERNET_SCHEME_HTTPS;
    return true;
}

static std::string HttpGetString(const std::string& url) {
    Url u; if (!ParseUrl(url, u)) return "";
    HINTERNET s = WinHttpOpen(L"KLMusic-Setup/1.0.21", WINHTTP_ACCESS_TYPE_DEFAULT_PROXY,
                              WINHTTP_NO_PROXY_NAME, WINHTTP_NO_PROXY_BYPASS, 0);
    if (!s) return "";
    WinHttpSetTimeouts(s, 8000, 8000, 15000, 15000);
    HINTERNET c = WinHttpConnect(s, u.host.c_str(), u.port, 0);
    HINTERNET r = c ? WinHttpOpenRequest(c, L"GET", u.path.c_str(), nullptr,
                        WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES,
                        u.https ? WINHTTP_FLAG_SECURE : 0) : nullptr;
    std::string body;
    if (r && WinHttpSendRequest(r, WINHTTP_NO_ADDITIONAL_HEADERS, 0, nullptr, 0, 0, 0) &&
        WinHttpReceiveResponse(r, nullptr)) {
        char buf[8192]; DWORD n;
        while (WinHttpReadData(r, buf, sizeof(buf), &n) && n) body.append(buf, n);
    }
    if (r) WinHttpCloseHandle(r);
    if (c) WinHttpCloseHandle(c);
    WinHttpCloseHandle(s);
    return body;
}

// 从 versions 接口取 desktop 通道 url/sha256/size（简单字符串解析，失败用内置兜底）
static bool FetchLatest(std::string& url, std::string& sha, long long& size) {
    std::string j = HttpGetString("https://klmusic.example.com/api/public/versions");
    if (j.empty()) j = HttpGetString("https://mirror1.example.com/api/public/versions");
    size_t d = j.find("\"desktop\"");
    if (d == std::string::npos) return false;
    auto field = [&](const char* key) -> std::string {
        size_t p = j.find(key, d); if (p == std::string::npos) return "";
        p = j.find(':', p); if (p == std::string::npos) return "";
        size_t a = j.find('"', p); if (a == std::string::npos) return "";
        size_t b = j.find('"', a + 1); if (b == std::string::npos) return "";
        return j.substr(a + 1, b - a - 1);
    };
    std::string rel = field("\"url\"");
    sha = field("\"sha256\"");
    size_t sp = j.find("\"size\"", d);
    size = sp == std::string::npos ? 0 : atoll(j.c_str() + j.find(':', sp) + 1);
    if (rel.empty() || sha.size() != 64) return false;
    url = rel[0] == '/' ? "https://klmusic.example.com" + rel : rel;
    return true;
}

static long long ProbeSize(const std::string& url, double* kbpsOut = nullptr) {
    Url u; if (!ParseUrl(url, u)) return -1;
    HINTERNET s = WinHttpOpen(L"KLMusic-Setup/1.0.21", WINHTTP_ACCESS_TYPE_DEFAULT_PROXY,
                              WINHTTP_NO_PROXY_NAME, WINHTTP_NO_PROXY_BYPASS, 0);
    if (!s) return -1;
    WinHttpSetTimeouts(s, 8000, 8000, 15000, 15000);
    HINTERNET c = WinHttpConnect(s, u.host.c_str(), u.port, 0);
    HINTERNET r = c ? WinHttpOpenRequest(c, L"GET", u.path.c_str(), nullptr,
                        WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES,
                        u.https ? WINHTTP_FLAG_SECURE : 0) : nullptr;
    long long total = -1;
    if (r) {
        WinHttpAddRequestHeaders(r, L"Range: bytes=0-524287", -1, WINHTTP_ADDREQ_FLAG_ADD); // 测速512KB
        DWORD tick0 = GetTickCount();
        if (WinHttpSendRequest(r, WINHTTP_NO_ADDITIONAL_HEADERS, 0, nullptr, 0, 0, 0) &&
            WinHttpReceiveResponse(r, nullptr)) {
            wchar_t buf[512]; DWORD len = sizeof(buf);
            if (WinHttpQueryHeaders(r, WINHTTP_QUERY_CONTENT_RANGE,
                    WINHTTP_HEADER_NAME_BY_INDEX, buf, &len, WINHTTP_NO_HEADER_INDEX)) {
                std::wstring w = buf; size_t sl = w.rfind(L'/');
                if (sl != std::wstring::npos) total = _wtoi64(w.c_str() + sl + 1);
            }
            char body[65536]; DWORD n; long long got = 0;
            while (WinHttpReadData(r, body, sizeof(body), &n) && n) got += n;
            if (kbpsOut) {
                double sec = std::max(0.05, (GetTickCount() - tick0) / 1000.0);
                *kbpsOut = got / 1024.0 / sec;
            }
            if (got < 1024) total = -1;
        }
        WinHttpCloseHandle(r);
    }
    if (c) WinHttpCloseHandle(c);
    WinHttpCloseHandle(s);
    return total;
}

static bool DownloadRange(const std::string& url, const std::wstring& dest,
                          long long start, long long end) {
    for (int attempt = 0; attempt < 2; attempt++) {
        Url u; if (!ParseUrl(url, u)) return false;
        HINTERNET s = WinHttpOpen(L"KLMusic-Setup/1.0.21", WINHTTP_ACCESS_TYPE_DEFAULT_PROXY,
                                  WINHTTP_NO_PROXY_NAME, WINHTTP_NO_PROXY_BYPASS, 0);
        if (!s) continue;
        WinHttpSetTimeouts(s, 8000, 8000, 30000, 30000);
        HINTERNET c = WinHttpConnect(s, u.host.c_str(), u.port, 0);
        HINTERNET r = c ? WinHttpOpenRequest(c, L"GET", u.path.c_str(), nullptr,
                            WINHTTP_NO_REFERER, WINHTTP_DEFAULT_ACCEPT_TYPES,
                            u.https ? WINHTTP_FLAG_SECURE : 0) : nullptr;
        bool ok = false;
        if (r) {
            wchar_t hdr[128];
            wsprintfW(hdr, L"Range: bytes=%I64d-%I64d", start, end);
            WinHttpAddRequestHeaders(r, hdr, -1, WINHTTP_ADDREQ_FLAG_ADD);
            if (WinHttpSendRequest(r, WINHTTP_NO_ADDITIONAL_HEADERS, 0, nullptr, 0, 0, 0) &&
                WinHttpReceiveResponse(r, nullptr)) {
                DWORD code = 0, cl = sizeof(code);
                WinHttpQueryHeaders(r, WINHTTP_QUERY_STATUS_CODE | WINHTTP_QUERY_FLAG_NUMBER,
                    WINHTTP_HEADER_NAME_BY_INDEX, &code, &cl, WINHTTP_NO_HEADER_INDEX);
                if (code == 206) {
                    HANDLE f = CreateFileW(dest.c_str(), GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE,
                                           nullptr, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
                    if (f != INVALID_HANDLE_VALUE) {
                        LARGE_INTEGER li; li.QuadPart = start;
                        SetFilePointerEx(f, li, nullptr, FILE_BEGIN);
                        char buf[65536]; DWORD n; long long got = 0;
                        ok = true;
                        while (WinHttpReadData(r, buf, sizeof(buf), &n) && n) {
                            DWORD w; WriteFile(f, buf, n, &w, nullptr);
                            got += n; g_done += n;
                        }
                        if (got != end - start + 1) { ok = false; g_done -= got; }
                        CloseHandle(f);
                    }
                }
            }
            WinHttpCloseHandle(r);
        }
        if (c) WinHttpCloseHandle(c);
        WinHttpCloseHandle(s);
        if (ok) return true;
        Sleep(500 * (attempt + 1));
    }
    return false;
}

static std::string Sha256File(const std::wstring& path) {
    HANDLE f = CreateFileW(path.c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr,
                           OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (f == INVALID_HANDLE_VALUE) return "";
    BCRYPT_ALG_HANDLE alg; BCRYPT_HASH_HANDLE h;
    if (BCryptOpenAlgorithmProvider(&alg, BCRYPT_SHA256_ALGORITHM, nullptr, 0) < 0) { CloseHandle(f); return ""; }
    BCryptCreateHash(alg, &h, nullptr, 0, nullptr, 0, 0);
    char buf[1 << 20]; DWORD n;
    while (ReadFile(f, buf, sizeof(buf), &n, nullptr) && n)
        BCryptHashData(h, (PUCHAR)buf, n, 0);
    CloseHandle(f);
    unsigned char digest[32];
    BCryptFinishHash(h, digest, 32, 0);
    BCryptDestroyHash(h); BCryptCloseAlgorithmProvider(alg, 0);
    char hex[65];
    for (int i = 0; i < 32; i++) sprintf(hex + i * 2, "%02x", digest[i]);
    return hex;
}

static bool RunWait(const std::wstring& cmd) {
    STARTUPINFOW si{sizeof(si)}; PROCESS_INFORMATION pi{};
    si.dwFlags = STARTF_USESHOWWINDOW; si.wShowWindow = SW_HIDE;
    std::vector<wchar_t> buf(cmd.begin(), cmd.end()); buf.push_back(0);
    if (!CreateProcessW(nullptr, buf.data(), nullptr, nullptr, FALSE,
                        CREATE_NO_WINDOW, nullptr, nullptr, &si, &pi)) return false;
    WaitForSingleObject(pi.hProcess, INFINITE);
    DWORD code = 1; GetExitCodeProcess(pi.hProcess, &code);
    CloseHandle(pi.hProcess); CloseHandle(pi.hThread);
    return code == 0;
}

static void MakeShortcut(const std::wstring& lnk, const std::wstring& target) {
    CoInitialize(nullptr);
    IShellLinkW* sl = nullptr;
    if (SUCCEEDED(CoCreateInstance(CLSID_ShellLink, nullptr, CLSCTX_INPROC_SERVER,
                                   IID_IShellLinkW, (void**)&sl))) {
        sl->SetPath(target.c_str());
        std::wstring dir = target.substr(0, target.rfind(L'\\'));
        sl->SetWorkingDirectory(dir.c_str());
        sl->SetIconLocation(target.c_str(), 0);
        IPersistFile* pf = nullptr;
        if (SUCCEEDED(sl->QueryInterface(IID_IPersistFile, (void**)&pf))) {
            pf->Save(lnk.c_str(), TRUE); pf->Release();
        }
        sl->Release();
    }
    CoUninitialize();
}

static void InstallThread(std::wstring instDir) {
    auto fail = [](const wchar_t* msg) {
        SetStatus(msg); EnableWindow(g_btn, TRUE); g_busy = false;
    };
    SetStatus(L"正在获取最新版本…");
    std::string url = kFallbackUrl, sha = kFallbackSha; long long size = 0;
    FetchLatest(url, sha, size);
    std::string fileName = url.substr(url.rfind('/') + 1);

    // 选线：逐镜像探大小，取第一个通的为主线，其余通的作分片线
    std::vector<std::string> candidates;
    for (auto m : kMirrors) candidates.push_back(std::string(m) + fileName);
    // GitHub Release 镜像线：gh-proxy（默认）+ ghfast（备用）+ GitCode（国内）
    // + GitHub 原版 + 清华 TUNA；探活不过/大小不一致自动排除。
    // WinHTTP 默认跟随重定向，Range 探活要求 206+Content-Range，不兼容的线自动淘汰。
    candidates.push_back("https://gh-proxy.com/https://github.com/ChinaKL/klmusic/releases/latest/download/" + fileName);
    candidates.push_back("https://ghfast.top/https://github.com/ChinaKL/klmusic/releases/latest/download/" + fileName);
    {   // GitCode 按 tag 下载：从整包文件名尾部取版本号，v 前缀与无前缀都试
        size_t dot = fileName.rfind(".zip");
        size_t dash = dot == std::string::npos ? dot : fileName.rfind('-', dot);
        if (dash != std::string::npos && dot > dash + 1) {
            std::string ver = fileName.substr(dash + 1, dot - dash - 1);
            bool digits = ver.find_first_not_of("0123456789.") == std::string::npos;
            if (digits) {
                candidates.push_back("https://gitcode.com/ChinaKL/klmusic/releases/download/v" + ver + "/" + fileName);
                candidates.push_back("https://gitcode.com/ChinaKL/klmusic/releases/download/" + ver + "/" + fileName);
            }
        }
    }
    candidates.push_back("https://github.com/ChinaKL/klmusic/releases/latest/download/" + fileName);
    candidates.push_back("https://mirrors.tuna.tsinghua.edu.cn/github-release/ChinaKL/klmusic/" + fileName);
    struct ProbeRes { std::string url; long long total; double kbps; };
    std::vector<ProbeRes> results(candidates.size());
    {
        std::vector<std::thread> ths;
        for (size_t i = 0; i < candidates.size(); i++)
            ths.emplace_back([&, i]() {
                double kbps = 0;
                long long t = ProbeSize(candidates[i], &kbps);
                results[i] = {candidates[i], t, kbps};
            });
        for (auto& th : ths) th.join();
    }
    std::sort(results.begin(), results.end(),
              [](const ProbeRes& a, const ProbeRes& b) { return a.kbps > b.kbps; });
    std::vector<std::string> lines;
    long long total = -1;
    for (auto& r : results) {
        if (r.total <= 0) continue;
        if (total < 0) total = r.total;
        if (r.total == total) lines.push_back(r.url);
    }
    if (lines.empty() || total <= 0) return fail(L"下载失败：所有线路不通，请检查网络后重试");
    if (size > 0 && size != total) { /* 以探活大小为准，sha 仍校验 */ }
    g_total = total; g_done = 0;

    wchar_t tmp[MAX_PATH]; GetTempPathW(MAX_PATH, tmp);
    std::wstring zip = std::wstring(tmp) + L"KLMusic-Desktop-setup.zip";
    std::wstring statePath = zip + L".state";
    const long long chunk = 512 * 1024; // 512KB分片（老大定的）
    int chunks = (int)((total + chunk - 1) / chunk);
    // 断点续传：.state 记录已完成分片，中断后重开只补缺片
    std::set<int> doneChunks;
    {
        WIN32_FILE_ATTRIBUTE_DATA fad{};
        bool sizeOk = GetFileAttributesExW(zip.c_str(), GetFileExInfoStandard, &fad) &&
            ((long long)fad.nFileSizeHigh << 32 | fad.nFileSizeLow) == total;
        FILE* sf = sizeOk ? _wfopen(statePath.c_str(), L"r") : nullptr;
        if (sf) {
            long long st = 0; int idx;
            if (fscanf(sf, "%lld", &st) == 1 && st == total)
                while (fscanf(sf, "%d", &idx) == 1)
                    if (idx >= 0 && idx < chunks) doneChunks.insert(idx);
            fclose(sf);
        }
        if (doneChunks.empty()) {
            HANDLE f = CreateFileW(zip.c_str(), GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS,
                                   FILE_ATTRIBUTE_NORMAL, nullptr);
            if (f == INVALID_HANDLE_VALUE) return fail(L"无法创建临时文件");
            LARGE_INTEGER li; li.QuadPart = total;
            SetFilePointerEx(f, li, nullptr, FILE_BEGIN); SetEndOfFile(f); CloseHandle(f);
            DeleteFileW(statePath.c_str());
        } else {
            long long resumed = 0;
            for (int i : doneChunks) resumed += std::min(chunk, total - (long long)i * chunk);
            g_done = resumed; g_startBytes = resumed; g_startTick = GetTickCount();
            SetStatus(L"断点续传：只补剩余部分…");
        }
    }
    std::mutex stateMutex;
    auto saveState = [&]() {
        std::lock_guard<std::mutex> lock(stateMutex);
        FILE* sf = _wfopen(statePath.c_str(), L"w");
        if (!sf) return;
        fprintf(sf, "%lld\n", total);
        for (int i : doneChunks) fprintf(sf, "%d\n", i);
        fclose(sf);
    };

    if (doneChunks.empty()) SetStatus(L"正在多线程下载主程序…");
    std::atomic<int> next{0}; std::atomic<bool> ok{true};
    std::vector<std::thread> workers;
    int threadCount = (int)std::min<size_t>(48, lines.size() * 4); // 12线尽量拉满，每线4线程；服务器限8位更新用户，超限429切线重试
    for (int i = 0; i < threadCount; i++) {
        workers.emplace_back([&, i]() {
            int home = i % (int)lines.size();
            while (ok) {
                int idx = next.fetch_add(1);
                if (idx >= chunks) return;
                { std::lock_guard<std::mutex> lock(stateMutex);
                  if (doneChunks.count(idx)) continue; }
                long long s = (long long)idx * chunk;
                long long e = std::min(total - 1, s + chunk - 1);
                bool got = false;
                for (int round = 0; round < 12 && !got; round++) {
                    for (size_t k = 0; k < lines.size() && !got; k++)
                        got = DownloadRange(lines[(home + k) % lines.size()], zip, s, e);
                    if (!got) Sleep(2000); // 几条镜像挂了切其他线，全挂等一轮不断联
                }
                if (!got) { ok = false; return; }
                { std::lock_guard<std::mutex> lock(stateMutex); doneChunks.insert(idx); }
                saveState();
            }
        });
    }
    for (auto& t : workers) t.join();
    if (!ok) return fail(L"下载中断：已下载部分保留，重新打开安装程序断点续传");

    SetStatus(L"正在校验…");
    if (Sha256File(zip) != sha) return fail(L"校验失败，已取消安装，请重试");

    SetStatus(L"正在安装…");
    CreateDirectoryW(instDir.c_str(), nullptr);
    // 关旧进程后解压覆盖
    RunWait(L"taskkill /IM KLMusic.exe /F");
    Sleep(600);
    bool extracted = RunWait(L"tar.exe -xf \"" + zip + L"\" -C \"" + instDir + L"\"");
    if (!extracted)
        extracted = RunWait(L"powershell.exe -NoProfile -ExecutionPolicy Bypass -Command \"Expand-Archive -Force -LiteralPath '"
                            + zip + L"' -DestinationPath '" + instDir + L"'\"");
    DeleteFileW(zip.c_str()); DeleteFileW(statePath.c_str());
    std::wstring exe = instDir + L"\\KLMusic.exe";
    if (!extracted || GetFileAttributesW(exe.c_str()) == INVALID_FILE_ATTRIBUTES)
        return fail(L"解压失败，请重试或到官网下载完整包");

    // 桌面 + 开始菜单快捷方式
    wchar_t desktop[MAX_PATH], programs[MAX_PATH];
    SHGetFolderPathW(nullptr, CSIDL_DESKTOPDIRECTORY, nullptr, 0, desktop);
    MakeShortcut(std::wstring(desktop) + L"\\KL Music.lnk", exe);
    SHGetFolderPathW(nullptr, CSIDL_PROGRAMS, nullptr, 0, programs);
    std::wstring menuDir = std::wstring(programs) + L"\\KL Music";
    CreateDirectoryW(menuDir.c_str(), nullptr);
    MakeShortcut(menuDir + L"\\KL Music.lnk", exe);

    // 卸载信息（当前用户，无需管理员）
    HKEY key;
    if (RegCreateKeyExW(HKEY_CURRENT_USER,
            L"Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\KLMusic",
            0, nullptr, 0, KEY_WRITE, nullptr, &key, nullptr) == ERROR_SUCCESS) {
        auto setStr = [&](const wchar_t* n, const std::wstring& v) {
            RegSetValueExW(key, n, 0, REG_SZ, (const BYTE*)v.c_str(),
                           (DWORD)((v.size() + 1) * sizeof(wchar_t)));
        };
        setStr(L"DisplayName", L"KL Music 电脑版");
        setStr(L"DisplayVersion", kVersion);
        setStr(L"Publisher", L"KL Music");
        setStr(L"InstallLocation", instDir);
        setStr(L"DisplayIcon", exe);
        setStr(L"UninstallString", L"cmd /c rmdir /s /q \"" + instDir + L"\"");
        RegCloseKey(key);
    }

    SendMessageW(g_prog, PBM_SETPOS, 100, 0);
    SetStatus(L"安装完成，正在启动…");
    ShellExecuteW(nullptr, L"open", exe.c_str(), nullptr, instDir.c_str(), SW_SHOWNORMAL);
    Sleep(800);
    PostMessageW(g_hwnd, WM_CLOSE, 0, 0);
}

static LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
    switch (msg) {
    case WM_CREATE: {
        g_fontTitle = CreateFontW(-S(26), 0, 0, 0, FW_BOLD, 0, 0, 0, DEFAULT_CHARSET,
            0, 0, CLEARTYPE_QUALITY, 0, L"Microsoft YaHei UI");
        g_fontSub = CreateFontW(-S(14), 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET,
            0, 0, CLEARTYPE_QUALITY, 0, L"Microsoft YaHei UI");
        g_fontBody = CreateFontW(-S(15), 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET,
            0, 0, CLEARTYPE_QUALITY, 0, L"Microsoft YaHei UI");
        g_fontBtn = CreateFontW(-S(16), 0, 0, 0, FW_BOLD, 0, 0, 0, DEFAULT_CHARSET,
            0, 0, CLEARTYPE_QUALITY, 0, L"Microsoft YaHei UI");
        g_brBg = CreateSolidBrush(RGB(0xee, 0xf4, 0xff));
        g_brCard = CreateSolidBrush(RGB(0xff, 0xff, 0xff));
        g_brEdit = CreateSolidBrush(RGB(0xf4, 0xf8, 0xff));
        auto stat = [&](const wchar_t* t, int x, int y, int w, int h, int id, HFONT f) {
            HWND c = CreateWindowExW(WS_EX_TRANSPARENT, L"STATIC", t,
                WS_CHILD | WS_VISIBLE | SS_LEFT, S(x), S(y), S(w), S(h), hwnd, (HMENU)(INT_PTR)id, nullptr, nullptr);
            SendMessageW(c, WM_SETFONT, (WPARAM)f, TRUE);
            return c;
        };
        stat(L"KL Music 电脑版", 40, 28, 372, 34, 10, g_fontTitle);
        stat(L"小安装包 · 多镜像多线程下载 · 断点续传", 40, 66, 372, 22, 11, g_fontSub);
        stat(L"安装位置（默认优先 D 盘）", 40, 122, 420, 22, 12, g_fontBody);
        g_edit = CreateWindowExW(0, L"EDIT", DefaultInstallDir().c_str(),
                      WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL | WS_BORDER,
                      S(40), S(148), S(424), S(36), hwnd, nullptr, nullptr, nullptr);
        SendMessageW(g_edit, EM_SETMARGINS, EC_LEFTMARGIN | EC_RIGHTMARGIN,
                     MAKELPARAM(S(8), S(8)));
        SendMessageW(g_edit, WM_SETFONT, (WPARAM)g_fontBody, TRUE);
        g_prog = CreateWindowW(L"msctls_progress32", nullptr, WS_CHILD | WS_VISIBLE,
                      S(40), S(200), S(424), S(14), hwnd, nullptr, nullptr, nullptr);
        SendMessageW(g_prog, PBM_SETRANGE, 0, MAKELPARAM(0, 100));
        SendMessageW(g_prog, PBM_SETBARCOLOR, 0, (LPARAM)RGB(0x2f, 0x7b, 0xff));
        SendMessageW(g_prog, PBM_SETBKCOLOR, 0, (LPARAM)RGB(0xe3, 0xec, 0xfb));
        g_status = stat(L"点击安装后将远程下载主程序（约 85MB）", 40, 224, 424, 22, 13, g_fontSub);
        g_btn = CreateWindowW(L"BUTTON", L"立即安装",
                      WS_CHILD | WS_VISIBLE | BS_OWNERDRAW | BS_DEFPUSHBUTTON,
                      S(344), S(258), S(120), S(42), hwnd, (HMENU)1, nullptr, nullptr);
        SendMessageW(g_btn, WM_SETFONT, (WPARAM)g_fontBtn, TRUE);
        // KLUI 自绘窗口按钮（无 Windows 原生上边框）
        auto winBtn = [&](const wchar_t* t, int x, int id) {
            HWND b = CreateWindowW(L"BUTTON", t,
                WS_CHILD | WS_VISIBLE | BS_OWNERDRAW, S(x), S(14), S(42), S(44),
                hwnd, (HMENU)(INT_PTR)id, nullptr, nullptr);
            SendMessageW(b, WM_SETFONT, (WPARAM)g_fontBtn, TRUE);
        };
        winBtn(L"—", 420, 2);
        winBtn(L"✕", 462, 3);
        SetTimer(hwnd, 1, 200, nullptr);
        return 0;
    }
    case WM_ERASEBKGND: {
        HDC dc = (HDC)wp; RECT rc; GetClientRect(hwnd, &rc);
        FillRect(dc, &rc, g_brBg);
        RECT head{S(16), S(14), rc.right - S(16), S(102)};
        FillGradient(dc, head, 0);
        RECT card{S(16), S(112), rc.right - S(16), rc.bottom - S(14)};
        FillRound(dc, card, 0, RGB(0xff, 0xff, 0xff));
        return 1;
    }
    case WM_CTLCOLORSTATIC: {
        HDC dc = (HDC)wp; int id = GetDlgCtrlID((HWND)lp);
        SetBkMode(dc, TRANSPARENT);
        SetTextColor(dc, (id == 10 || id == 11) ? RGB(0xff, 0xff, 0xff)
                         : id == 12 ? RGB(0x1c, 0x2b, 0x3a) : RGB(0x5b, 0x6b, 0x82));
        return (LRESULT)GetStockObject(HOLLOW_BRUSH);
    }
    case WM_CTLCOLOREDIT: {
        HDC dc = (HDC)wp;
        SetBkColor(dc, RGB(0xf4, 0xf8, 0xff));
        SetTextColor(dc, RGB(0x1c, 0x2b, 0x3a));
        return (LRESULT)g_brEdit;
    }
    case WM_DRAWITEM: {
        auto* di = (DRAWITEMSTRUCT*)lp;
        if (di->CtlID == 2 || di->CtlID == 3) {
            FillRound(di->hDC, di->rcItem, 0,
                      (di->itemState & ODS_SELECTED) ? RGB(0x1d, 0x6f, 0xd8)
                                                     : RGB(0x3d, 0x8b, 0xe8));
            SetBkMode(di->hDC, TRANSPARENT);
            SetTextColor(di->hDC, RGB(0xff, 0xff, 0xff));
            SelectObject(di->hDC, g_fontBtn);
            wchar_t txt[8]; GetWindowTextW(di->hwndItem, txt, 8);
            DrawTextW(di->hDC, txt, -1, &di->rcItem,
                      DT_CENTER | DT_VCENTER | DT_SINGLELINE);
            return TRUE;
        }
        if (di->CtlID == 1) {
            bool dis = (di->itemState & ODS_DISABLED) != 0;
            if (dis) FillRound(di->hDC, di->rcItem, 0, RGB(0xb9, 0xc9, 0xde));
            else FillGradient(di->hDC, di->rcItem, 0);
            SetBkMode(di->hDC, TRANSPARENT);
            SetTextColor(di->hDC, RGB(0xff, 0xff, 0xff));
            SelectObject(di->hDC, g_fontBtn);
            wchar_t txt[64]; GetWindowTextW(di->hwndItem, txt, 64);
            DrawTextW(di->hDC, txt, -1, &di->rcItem,
                      DT_CENTER | DT_VCENTER | DT_SINGLELINE);
            return TRUE;
        }
        return FALSE;
    }
    case WM_TIMER:
        if (g_total > 0 && g_busy) {
            long long d = g_done.load();
            SendMessageW(g_prog, PBM_SETPOS, (WPARAM)(d * 100 / g_total), 0);
            wchar_t buf[160];
            double sec = std::max(0.1, (GetTickCount() - g_startTick) / 1000.0);
            long long kbps = (long long)((d - g_startBytes) / 1024.0 / sec);
            wsprintfW(buf, L"正在下载… %I64d%% · %I64d KB/s（%I64d / %I64d MB）",
                      d * 100 / g_total, kbps, d / 1048576, g_total / 1048576);
            if (d < g_total) SetStatus(buf);
        }
        return 0;
    case WM_NCHITTEST: {
        POINT pt{GET_X_LPARAM(lp), GET_Y_LPARAM(lp)};
        ScreenToClient(hwnd, &pt);
        if (pt.y >= 0 && pt.y < S(104) && pt.x < S(412)) return HTCAPTION;
        return HTCLIENT;
    }
    case WM_COMMAND:
        if (LOWORD(wp) == 2) { ShowWindow(hwnd, SW_MINIMIZE); return 0; }
        if (LOWORD(wp) == 3) { DestroyWindow(hwnd); return 0; }
        if (LOWORD(wp) == 1 && !g_busy) {
            wchar_t dir[MAX_PATH];
            GetWindowTextW(g_edit, dir, MAX_PATH);
            if (!dir[0]) { SetStatus(L"请填写安装位置"); return 0; }
            g_busy = true; g_startBytes = 0; g_startTick = GetTickCount(); EnableWindow(g_btn, FALSE);
            std::thread(InstallThread, std::wstring(dir)).detach();
        }
        return 0;
    case WM_DESTROY:
        PostQuitMessage(0); return 0;
    }
    return DefWindowProcW(hwnd, msg, wp, lp);
}

int WINAPI wWinMain(HINSTANCE h, HINSTANCE, LPWSTR, int show) {
    // 静默模式 /S：默认位置直接装（软件内更新调用兼容）
    bool silent = wcsstr(GetCommandLineW(), L"/S") != nullptr;
    INITCOMMONCONTROLSEX icc{sizeof(icc), ICC_PROGRESS_CLASS};
    InitCommonControlsEx(&icc);
    WNDCLASSW wc{}; wc.style = CS_DROPSHADOW; wc.lpfnWndProc = WndProc; wc.hInstance = h;
    wc.lpszClassName = L"KLMusicSetup"; wc.hbrBackground = CreateSolidBrush(RGB(0xee, 0xf4, 0xff));
    wc.hCursor = LoadCursor(nullptr, IDC_ARROW);
    wc.hIcon = LoadIcon(h, MAKEINTRESOURCE(1));
    RegisterClassW(&wc);
    // DPI 感知 + 按比例放大坐标：150% 缩放下清晰且不错位
    {
        HMODULE u32 = GetModuleHandleW(L"user32.dll");
        auto setCtx = (BOOL(WINAPI*)(HANDLE))GetProcAddress(u32, "SetProcessDpiAwarenessContext");
        if (setCtx) setCtx((HANDLE)-4); // PER_MONITOR_AWARE_V2
        auto getDpi = (UINT(WINAPI*)())GetProcAddress(u32, "GetDpiForSystem");
        if (getDpi) g_scale = getDpi() / 96.0;
        if (g_scale < 1.0) g_scale = 1.0;
    }
    int sw = GetSystemMetrics(SM_CXSCREEN), sh = GetSystemMetrics(SM_CYSCREEN);
    g_hwnd = CreateWindowW(wc.lpszClassName, L"KL Music 安装程序",
        WS_POPUP | WS_CLIPCHILDREN,
        (sw - S(520)) / 2, (sh - S(356)) / 2, S(520), S(356), nullptr, nullptr, h, nullptr);
    // 方正格式：不再圆角裁剪窗口
    ShowWindow(g_hwnd, silent ? SW_HIDE : show);
    if (silent) {
        g_busy = true; g_startTick = GetTickCount();
        std::thread(InstallThread, DefaultInstallDir()).detach();
    }
    MSG m;
    while (GetMessageW(&m, nullptr, 0, 0)) { TranslateMessage(&m); DispatchMessageW(&m); }
    return 0;
}
