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
完整条款见 [LICENSE](LICENSE)，与 MIT 冲突处以 LICENSE 自定义条款为准。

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
自定义授权（基于 MIT，附加二改明示条件），见 [LICENSE](LICENSE)。
二改必须明示「基于 ChinaKL 的 KLMusic 二次开发」并附原仓库链接，详见上文「二改授权」与 LICENSE 全文。

## 第三方出处 / Third-Party Credits

本项目音质增强/DSP 部分参考了以下开源项目的结构、参数与思路，
实现代码为本项目自写；各项目版权与许可归原作者所有，
再分发时须同时遵守其各自许可（尤其 GPL 项目的传染性条款）：

- **JamesDSP / RootlessJamesDSP**（GPL）：混响的 Freeverb 式
  8 梳状滤波 + 4 全通滤波结构、调谐参数、声场/动态低音思路。
  未直接复制其 GPL 代码；如后续引入其代码，须按 GPL 履行义务。
- **Freeverb**（Jezar）：混响梳状/全通调谐参数来源。
- **Equalizer**（com.kaplan.simpleequalize）：低音增强的多频段
  动态压缩思路（查实其走系统 DynamicsProcessing，本项目自写等效）。
- **DSRE-Mobile**（MIT）：高频修复/谐波激励思路。
- **MyPlayer_Android**（MIT）：实时 DSP 链、声场拓宽思路。
- **audiophile-music-player**（MIT）：有损修复谐波合成思路。

其他第三方：COUI-Kit（com.itos.coui，界面组件）、
sherpa-onnx / Montreal Forced Aligner（逐字对齐模型）、
Avalonia / LibVLC（电脑版）、酷我/酷狗/网易云公开音源接口。
音乐版权归原平台与权利方所有。
