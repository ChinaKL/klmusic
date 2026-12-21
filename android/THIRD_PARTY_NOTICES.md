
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
