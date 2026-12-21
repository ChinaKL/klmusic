# KLMusic

KLMusic 电脑版（Windows）与安卓版前端开源源码，官网与源码同仓库维护。

- 仓库：https://github.com/ChinaKL/klmusic
- 电脑版源码：[`desktop/`](desktop/)
- 安卓版源码：[`android/`](android/)
- 官网文件：根目录 `index.html`、`versions.json`（保持不变）

以下为两端包内 README 合并内容，含二改条款；各端原文亦保留在对应目录的 README 中。

---

## 电脑版（desktop/）

# KL Music 电脑版（前端开源）

Windows 桌面音乐播放器前端，Avalonia + LibVLC，方正硬朗界面，
为低性能电脑优化（目标机 i5-2430M / 4GB / Win10 150% 缩放）。

## 二改授权（必读）
允许二改、分发与商用，但任何二改版、fork、打包分发或二次发布，
必须在 README 顶部、软件「关于/设置」页等用户可见显著位置明示
**「基于 ChinaKL 的 KLMusic 二次开发」**，并附可点击原仓库链接：
https://github.com/ChinaKL/klmusic

不得删除、隐藏、弱化该明示，不得改名冒充原创或官方版；
仅写在源码注释、提交记录或隐藏位置视为未明示。
下游再分发承担相同义务。未明示视为未授权、授权自动终止；
善意疏漏收到通知后 7 天内补正可恢复，恶意冒充除外。
完整条款见 [LICENSE](desktop/LICENSE)，与 MIT 冲突处以 LICENSE 自定义条款为准。

### 软件内跳转按钮规范（硬性）
二改版软件内「关于/设置」页必须放一个跳转按钮，规范如下，任一不达标视为未明示：
- **文案固定**：「基于 ChinaKL 的 KLMusic 二次开发 · 原仓库」，或分两行
  「基于 ChinaKL 的 KLMusic 二次开发」/「原仓库」，不得改字、缩写或换说法
- **位置**：关于/设置页首屏可见，无需滚动超过一屏，不得藏进二级菜单
- **最小尺寸**：宽 ≥160px、高 ≥44px（安卓按 dp 等效，即 160dp×44dp；电脑按 px），整按钮区域可点击
- **字体**：字号 ≥14px（安卓按 dp 等效，即 14dp；电脑按 px）、字重 ≥500、行高 ≥1.3
- **颜色对比**：文字与背景对比度 ≥4.5:1，不得与背景同色、透明、
  极小字号或低对比度；边框或填充须与周围可区分
- **跳转方式**：单击直接用系统浏览器打开 https://github.com/ChinaKL/klmusic ，
  不得先弹广告、登录、中间页或二次确认阻拦，不得失效或假链接
- **可用性**：触屏与电脑鼠标均可点，暗色与浅色主题下都清晰可见
- 缩小、隐藏、改文案、改链接，均视为未明示，按 LICENSE 违规终止处理


> 本仓库只开源**电脑版前端**。服务端、手机版、签名钥匙不在开源范围。
> 开源版已脱敏：官方 AppKey、服务器与镜像地址均为占位符
> （`klmusic.example.com`、`mirror*.example.com`），
> 自建服务端时请改成你自己的地址，并通过环境变量 `KL_APP_KEY` 注入钥匙。

## 下载成品
官网（短链接）：https://chinakl.qzz.io
- 电脑版小安装包：多镜像多线程下载主程序，差分更新，断点续传
- 手机正式版 / 测试版 / KL急救箱也在官网

## 功能
- 三源搜索（酷我 / 酷狗 / 网易），只放完整版原唱，无完整版拒绝试听
- 歌单 / 收藏云同步，本地备份
- 逐字歌词（中文）、屏幕悬浮歌词、全屏歌词
- 热搜与搜索历史、搜索框清空
- 断联提示横幅，恢复自动刷新
- 关闭二次确认，后台播放保活，1 分钟无播放自动退出
- 程序自更新：多镜像测速、差分包、SHA-256 校验
- 小安装包（`installer/Setup.cpp`，原生 Win32）：12 线候选并行测速下载

## 构建
需要 .NET 8 SDK：
```powershell
$env:KL_APP_KEY = "你的AppKey"
dotnet publish -c Release -r win-x64 --self-contained true -o publish
```
小安装包用 MSVC 编译 `installer/Setup.cpp`（含 `Setup.rc` 资源）。

## 赞助
KLMusic 免费使用，服务器与开发自掏腰包维护，欢迎支持：
- 爱发电：https://afdian.com/item/e8dfaef0fc9811f1928d525400c8052f
- 官网底部有微信 / 支付宝赞助码：https://chinakl.qzz.io

## 联系作者
QQ：490669990

## 许可
自定义授权（基于 MIT，附加二改明示条件），见 [LICENSE](desktop/LICENSE)。
二改必须明示「基于 ChinaKL 的 KLMusic 二次开发」并附原仓库链接，详见上文「二改授权」与 LICENSE 全文。第三方组件（Avalonia、LibVLC 等）遵循各自许可；
音乐内容版权归原权利方，本项目不提供音乐文件。

---

## 安卓版（android/）

# KLMusic Android 前端

KL音乐 Android 客户端前端源码（Kotlin + Jetpack Compose），版本基线 2.5.1。

## 二改授权（必读）
允许二改、分发与商用，但任何二改版、fork、打包分发或二次发布，
必须在 README 顶部、软件「关于/设置」页等用户可见显著位置明示
**「基于 ChinaKL 的 KLMusic 二次开发」**，并附可点击原仓库链接：https://github.com/ChinaKL/klmusic 。

不得删除、隐藏、弱化该明示，不得改名冒充原创或官方版；
仅写在源码注释、提交记录或隐藏位置视为未明示。
下游再分发承担相同义务。未明示视为未授权、授权自动终止；
善意疏漏收到通知后 7 天内补正可恢复，恶意冒充除外。
完整条款见 [LICENSE](android/LICENSE)，与 MIT 冲突处以 LICENSE 自定义条款为准。

### 软件内跳转按钮规范（硬性）
二改版软件内「关于/设置」页必须放一个跳转按钮，规范如下，任一不达标视为未明示：
- **文案固定**：「基于 ChinaKL 的 KLMusic 二次开发 · 原仓库」，或分两行
  「基于 ChinaKL 的 KLMusic 二次开发」/「原仓库」，不得改字、缩写或换说法
- **位置**：关于/设置页首屏可见，无需滚动超过一屏，不得藏进二级菜单
- **最小尺寸**：宽 ≥160px、高 ≥44px（安卓按 dp 等效，即 160dp×44dp；电脑按 px），整按钮区域可点击
- **字体**：字号 ≥14px（安卓按 dp 等效，即 14dp；电脑按 px）、字重 ≥500、行高 ≥1.3
- **颜色对比**：文字与背景对比度 ≥4.5:1，不得与背景同色、透明、
  极小字号或低对比度；边框或填充须与周围可区分
- **跳转方式**：单击直接用系统浏览器打开 https://github.com/ChinaKL/klmusic ，
  不得先弹广告、登录、中间页或二次确认阻拦，不得失效或假链接
- **可用性**：触屏与电脑鼠标均可点，暗色与浅色主题下都清晰可见
- 缩小、隐藏、改文案、改链接，均视为未明示，按 LICENSE 违规终止处理


## 功能
- 多音源搜索播放：酷我（Kuwo）、酷狗（Kugou）、网易云（Netease）接口，见 `data/KuwoApi.kt`、`data/KugouApi.kt`、`data/NeteaseApi.kt`
- 歌词、歌单、下载、播放服务、COUI 风格界面组件
- 账号、公告、更新检查等联网功能需自备后端

## 构建
用 Android Studio 打开本目录，或命令行：

```bash
./gradlew assembleDebug
```

## 配置（开源版已脱敏）
- 后端地址：`Auth.kt` 中 `AUTH_BASE_URL` 已改为占位 `https://klmusic.example.com`，改成你自己的后端
- AppKey：`Auth.kt` 中 `APP_KEY` 已改为占位 `YOUR_APP_KEY`
- 签名：仓库不含 keystore。release 签名口令从环境变量读取：
  `KL_KEYSTORE_PASSWORD`、`KL_KEY_PASSWORD`，keystore 文件自备放到根目录 `release.jks`

## 下载与赞助
- 官网：https://chinakl.qzz.io
- 爱发电赞助：https://afdian.com/item/e8dfaef0fc9811f1928d525400c8052f
- 联系作者 QQ：490669990

## 说明
音源接口为公开接口的调用方式整理，仅供学习交流；音乐版权归原平台与权利方所有。
本仓库不含服务器后端、签名密钥与任何账号凭据。

## 许可证
自定义授权（基于 MIT，附加二改明示条件），见 [LICENSE](android/LICENSE)。
二改必须明示「基于 ChinaKL 的 KLMusic 二次开发」并附原仓库链接，详见上文「二改授权」与 LICENSE 全文。

## 第三方出处

本项目参考或使用第三方开源项目，完整出处、版权与许可证说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)（另见 [android/THIRD_PARTY_NOTICES.md](android/THIRD_PARTY_NOTICES.md)、[desktop/THIRD_PARTY_NOTICES.md](desktop/THIRD_PARTY_NOTICES.md)）。主要出处包括 JamesDSP、Freeverb、Equalizer、DSRE、MyPlayer、audiophile、COUI、sherpa 与 Avalonia 等，以 THIRD_PARTY_NOTICES.md 为准。
