# EchoFlow

> 高审美的个人 Android 原生英语随身听与口语助手。
>
> A serene, craft-focused Android (API 29+) English listening & speaking companion with dual Aurora/Editorial home styles, offline bilingual Kokoro neural TTS, real-time dual-language captions, precision photo vocabulary pinning, and earphone-driven "Sandwich Rescue" listening.

---

## 直接下载安装（推荐）

无需自己编译，前往 [GitHub Releases](https://github.com/erenyeagerfreedo-eng/EchoFlow/releases) 下载最新 **`EchoFlow-v2.3.0.apk`**（约 **110 MB**，离线模型包支持首次按需断点续传下载）：

- **轻量安装包**：`v2.2.0` 起已将 `Zipformer-EN 20M int8`（36.5 MB）与 `kokoro-int8-multi-lang-v1_0`（126.9 MB）拆为独立资源包 `models-v1`，后续应用内更新不再重复下载大模型。
- **零成本离线功能**：母语播客随身听、耳机三明治精听、系统音/外界音实时双语字幕、中英离线发音全部**不需要任何 API Key** 即可免费使用。
- **按需接入 AI**：仅「实景拍照识物」「口语老友对话」「生成双人 AI 播客」需要填写你自己的 OpenAI 兼容 API Key（推荐阿里云百炼，支持粘贴 Key 一键自动匹配视觉/文本/听音模型）。

---

## 核心功能亮点

1. **双首页风格自由切换 + 圆形扩散主题切换**
   - 设置页一键切换 **沉浸光晕融合流（`AURORA`，默认）** 与 **静谧杂志纸感流（`EDITORIAL`）**，浅白 / 深黑 `2×2` 全联动（状态栏穿透、底部浮动 Dock、弹窗底色同步变化）。
   - 右上角月亮/太阳按钮触发基于 GPU 离屏录制的 **Circular Reveal 圆形扩散动效**，丝滑揭开新主题真实画面。
   - 配套设计规范已单独沉淀开源：[ambient-editorial-ui](https://github.com/erenyeagerfreedo-eng/ambient-editorial-ui)。

2. **随身听 · 杂志架 & 耳机三明治精听**
   - 日常 / 新闻 / 脱口秀 / 科技职场 / 故事科普多分类 RSS 播客，配 3 套真实刊物排版封面与 3D 景深轮播。
   - 点击即听未听新期、自动连播队列、**300 MB 缓存硬上限自动清理**（只清已听/最旧缓存音频，永不触碰照片/词库/统计）。
   - 锁屏与蓝牙耳机控制：**下一曲触发「三明治救场」**（`0.75x` 慢速重听 → 离线中文神经语音翻译播报 → `1.0x` 原速复听），同时自动标星存句。

3. **实景拍照精准锚点识词**
   - CameraX 全屏取景 + 双指/按钮变焦，拍完原地扫描流光动画（无转圈遮挡）。
   - 采用显式 `{"point": {"x", "y"}}` 坐标协议彻底消除不同视觉模型（Qwen-VL / Gemini）X/Y 轴颠倒问题；防重叠停靠算法 + 编号靶点 + 双层高对比引导线 + 选中聚焦淡出，点击即离线秒读音标与中文。

4. **口语老友 & 实时双语字幕**
   - 支持中英夹杂救场对话、多角色人设与长短期个性化记忆。
   - 系统内录 / 麦克风实时流式双语字幕悬浮窗，支持 **一键复制全部文本**。

5. **全历史统计 & FSRS 复盘**
   - 诚实计时（仅真实播放推进累计），首页直显今日与累计总听懂时长，点击弹出 8 周热力图。
   - 所有保存的表达、音频、抓句、照片与记忆均支持**长按删除**。

---

## 隐私与安全

- **无云端账号、无广告、无数据上报**：所有词库、照片、对话记忆、统计热力图均仅保存在手机本地 Room / DataStore。
- API Key 仅存储在你的本机设备上，直连你配置的模型服务商。

---

## 从源码编译

由于 GitHub 单文件限制为 100 MB，仓库源码未提交超大离线模型二进制与 AAR；如需自行编译，请从官方 [`k2-fsa/sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx/releases) 获取并放置到以下路径：

```text
app/libs/sherpa-onnx-1.12.1.aar
app/src/main/assets/asr-en/                 # sherpa-onnx-streaming-zipformer-en-20M-2023-02-17 (int8)
app/src/main/assets/kokoro-multi/           # kokoro-int8-multi-lang-v1_0
```

然后打开 Android Studio 或使用 Gradle 执行：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Windows 中文路径环境下可直接使用仓库根目录的 `build-apk.ps1`（自动挂载临时 ASCII 虚拟盘完成编译与单测）。

---

## 版本演进

完整演进记录见 [CHANGELOG.md](./CHANGELOG.md)：

- **v2.3.0**（当前稳定版）：接入阿里云百炼 `paraformer-v2` 单词级毫秒精准断句 API（15 分钟约 `¥0.07`，完整保留 MultiTTS 外置音色，无 Key 自动降级本地识别），并根治三明治功能偶尔不说中文的 3 处根因。
- **v2.2.7**：修复 MultiTTS 超时/打断后重读复读、三明治连按 `seekEpoch` 守卫、口语页自动隐藏悬浮播放器与键盘留白、口语 TTS 回调切主线程、精听详情页进度条松手跳转与悬浮卡下拉手势细节。
- **v2.2.6**：三明治救场全面重做（反应延迟回溯、无字幕 3.8s、实测句尾即停、AI 完整翻译去重标星、必恢复原倍速）、外置中文引擎动态超时防叠音、口语练习全面修复升级（多句累积/尾音冲刷/主线程回调/内置单次麦/Qwen-Omni 混合转写/译文/存词/说完发送），`BuddySpeakScreen` 寄存器降至 155。
- **v2.2.5**：全板块单句精细切分（0.35s 停顿 / 3.2s 微低谷 / 4.5s 硬上限 + 中英 1 对 1 二次拆分）并恢复完整准确翻译、修复波形与全屏字幕进度条拖动并立即打断旧伴读、更新检查改为多实时源并发取最高版本。
- **v2.2.4**：MultiTTS 轻量串行 `speak()` 直调与预合成熔断、离线播客短句节奏（0.45s 停顿 / 5.5s 上限）与 `≤ 18 字` 精简口语中文、悬浮卡删重复中文改为完整单句、新增整屏大字双语滚动字幕页。
- **v2.2.3**：检查更新改为优先走 `gh.catmak.name` / `raw.githubusercontent.com` 实时源，彻底消除 `jsDelivr` 12 小时缓存延迟。
- **v2.2.2**：MultiTTS 专属修复（`synthesizeToFile` 绕过音频通道 + 不覆写音色槽位）、全引擎提前 2 句预合成（< 30ms 出声）、连续流式识别 + 静音谷底吸附 + AI 润色翻译、切换纯英/中英瞬切不卡死、下一句精准归位防切词与歌词高亮底衬。
- **v2.2.1**：一键缓存同步生成精准中英伴读、RSS 列表优先走本地双语条目、未缓存点「中英」自动弹回纯英并提示、悬浮播放器内置音乐软件级双语实时滚动字幕。
- **v2.2.0**：离线语音包外置瘦身（314 MB → 110 MB）、HTTP `Range` 断点续传、单集精确断点续播、播客星标置顶、未缓存中英伴听一键引导、本地一键备份/恢复、通勤盲听复习、拍立得小组件智能轮播与一键复制诊断信息。
- **v2.1.1**：零成本应用内自更新（`latest.json` + jsDelivr 国内直连 + 可热切下载镜像 + 实时进度条 + 签名一致无损覆盖安装 + 自动清理旧缓存包）。
- **v2.1.0**：离线 VAD 静音切句精准双语伴读、修复 MultiTTS 唤醒、6 大鲜明板块（置顶入门慢听与爆笑脱口秀）+ 前台重探 + 4 态缓存进度环、系统控制中心/通知栏媒体卡片与续播队列修复、实时字幕单按钮双语/纯英切换与防乱跳及可选不保存、删除杂志纸感并丝滑化悬浮播放器。
- **v2.0.1**：中文语音三引擎（Edge 免费真人直连 / 定向绑定 MultiTTS / 内置离线）、在线播客前瞻顺序解码中英伴听、14 档零代理实测直连源、播放键物理反馈与缓冲转圈、拍照防遮挡与 TTS 尾音截断修复。
- **v2.0.0**：全局月相/晨曦悬浮播放器与对称光波条、折叠自由倍速、中英伴听/纯英精听双模式、三明治救场彻底修复、国内直连优先自动探活播客库、3 档听力难度与快拍识物 2–3s 提速防截断。
- **v1.8.1**：双首页风格自由切换、GPU 圆形扩散亮暗切换、晨雾清透光晕新图标、拍照识物 `(x, y)` 精准指向与 `VerifyError` 闪退根治。
- **v1.5.0**：离线中英双语 53 音色 Kokoro 神经语音包、真实杂志风 3D 封面架、耳机三明治中文朗读与 300 MB 缓存自动限额。
- **v1.0.0**：核心学习闭环初版（离线英文 ASR、RSS 随身听、拍照识物、口语老友、实时双语字幕与桌面小组件）。

---

## 应用内更新发版说明

后续发布新版本时：

1. 用同一签名密钥（本机 `~/.android/debug.keystore`）构建新 APK，确保覆盖安装保留全部用户数据；
2. 更新仓库根目录的 [`latest.json`](./latest.json)（`versionName`、`versionCode`、`sizeBytes`、`apkUrl` 与 `notes`）并推送到 `main`；
3. 发布对应 Tag 的 GitHub Release 并上传 APK，所有已安装旧版本的用户即可在 App 内直接收到更新弹窗。

## 技术栈

- **UI**: Kotlin · Jetpack Compose · Material 3 · Edge-to-Edge · GPU `rememberGraphicsLayer` Circular Reveal
- **Persistence**: Room · DataStore Preferences · File Cache Hygiene Manager
- **Audio & Offline AI**: `sherpa-onnx` (`Zipformer-EN 20M int8` + `kokoro-int8-multi-lang-v1_0`) · ML Kit Translate · MediaSession Foreground Service
- **Vision & Camera**: CameraX · Coil · ExifInterface · Custom `BubbleLayoutSolver`
- **Network**: OkHttp · Kotlinx Serialization · RSS/Atom Parser

## License

MIT © 2026 [erenyeagerfreedo-eng](https://github.com/erenyeagerfreedo-eng)
