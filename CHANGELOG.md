# Changelog

本项目的重要版本演进记录遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 风格。后续每一次功能迭代都将同步在此记录并保留对应 Git 提交。

---

## [Unreleased]

- 待后续迭代补充。

---

## [2.3.0] - 2027-01-01

### 百炼 paraformer-v2 词级毫秒精准断句 + 三明治不说中文根治

- **云端词级毫秒精准断句（`DashScopeAsrClient` / `ParaformerTranscriptParser`）**：
  - 有阿里云百炼 Key 时，双语时间轴优先走 `paraformer-v2`（15 分钟播客约 `¥0.07`，自动记入 API 用量），严格沿真实单词边界与句末标点切句，保护英文缩写并在超长句逗号/停顿处利落切分；
  - 国内直连播客直接提交 URL，本地缓存/海外播客自动走百炼临时 OSS 策略上传；无 Key 或云端不可用时自动无缝降级本地 `Zipformer-EN` 离线识别；
  - **完整保留 MultiTTS 外置音色**，不做双语成品音轨合成，零额外存储占用；已配置百炼 Key 时无需先下载 36MB 离线识别包即可直接缓存生成精准双语。
- **根治三明治救场偶尔不说中文**：
  - `ChineseVoiceSpeaker` 在 `playPreSynthesizedOrSpeak` / `speakChineseUnified` / `speakBlockingWithReason` 入口即刻重置 `stoppedByUser = false`，消除提前返回后误屏蔽兜底引擎的问题；
  - MultiTTS 首响等待由 `2.5s` 放宽至 `4.0s`；`EchoPlaybackService.speakChineseHelper` 在 Kokoro 未就绪时补全 `EdgeTtsClient` 兜底；
  - `waitUntilPositionOrCap` 增加 `enteredWindow` + `minPlayMs` 守卫修复异步 `seekTo` 竞态，阶段 2 翻译等待超时放宽至 `7.5s`，未缓存片段给出清晰中文提示。

---

## [2.2.7] - 2026-12-31

### 终审收口：防重读复读、连按三明治守卫、口语页防遮挡与细节打磨

- **防中文重读复读（`ChineseVoiceSpeaker`）**：已开播后的超时刹停返回 `true` 不再误切兜底引擎，新增 `stoppedByUser` 标记确保用户主动打断不触发 Edge/Kokoro 复读。
- **连按三明治并发守卫（`EchoPlaybackService`）**：`triggerSandwichInternal()` 的 `finally` 块全面增加 `seekEpoch == myEpoch` 守卫，避免旧三明治覆盖新三明治状态或提前还原 `0.75x` 慢速。
- **口语页防遮挡与键盘适配（`EchoAppRoot` / `BuddySpeakScreen`）**：切到 `BUDDY` Tab 自动隐藏悬浮播放器与背景遮罩；软键盘弹出时去掉多余的 `92dp` 底部留白；`tts.setOnStateChanged` 回调统一切回 `Dispatchers.Main`。
- **交互细节收口**：精听详情页 `RecordingPlayerCard` 进度条改为拖动实时预览、松手一次性跳转；悬浮卡下拉收起手势补 `rememberUpdatedState`。

---

## [2.2.6] - 2026-12-31

### 三明治救场全面重做、根治中英叠音与口语练习全量修复升级

- **根治中文与后续英文叠音（`ChineseVoiceSpeaker`）**：
  - 外置引擎（MultiTTS）朗读超时由固定 `7s` 改为按中文字数动态计算（`5.5s + 字数×360ms`，范围 `7.5s~28s`）；
  - `isSpeaking == false` 必须连续静音约 `800ms`（5 次轮询）才兜底判定结束，彻底杜绝句中逗号换气误判；
  - 真正超时必先调 `engine.stop()` 刹停，绝不留后台中文和下一句英文叠音。
- **三明治救场全面重做（`EchoPlaybackService` / `SandwichWindowSelector`）**：
  - 入口立刻递增 `seekEpoch`、取消伴读/预合成并刹停旧中文语音；
  - 反应延迟感知窗口：刚进下一句 `0~900ms` 触发时自动回溯到上一句，无字幕在线听紧凑截取最近 `3.8s`；
  - 阶段 1/3 改为实测 `currentPosition` 到句尾即停，不截半句也不拖泥带水；
  - 未缓存场景优先走 `polishAndTranslateBatch()` 润色并完整准确翻译，生词标星通过 `countVocabByExample` 去重；
  - `finally` 块必恢复原倍速并同步 `lastCompanionSegIdx`，防止中途取消卡死在 `0.75x` 或重复播报同一句。
- **口语练习全面审查修复与体验升级（`SimpleVadRecorder` / `BuddySpeakScreen` / `BuddySpeakComponents`）**：
  - 录音器修复：累积多句 endpoint 不再被停顿清空前半句；结束冲刷 `500ms` 静音吐出句尾单词；所有回调统一切回 `Dispatchers.Main`；新增 `30s` 安全上限、旧 `turn_*.wav` 自动清理（仅留最新 5 个）与挂断丢弃语义；
  - 去掉对国内手机常失效的 Google `RecognizerIntent`，单次麦键改为内置离线「点按说话 / 再点发送」，去掉发送假占位文本 `"(spoken audio turn)"` 改为 Qwen-Omni 转写兜底（支持中英混合）；
  - 与播客播放器互斥防撞音，离开页面清理 `tts` 回调防止切页自动开麦；
  - 新增「说完发送」按钮、AI 气泡内联「朗读 / 译文」、诊断卡一键「存词」（去重）、「新话题」重置、`imePadding()` 与键盘发送键；
  - 拆分 `BuddySpeakComponents.kt`，`BuddySpeakScreen` 字节码寄存器从 `233` 降至 `155`（全局最高 `225`，零 `VerifyError` 风险）。

---

## [2.2.5] - 2026-12-31

### 全板块单句切分、100% 准确翻译、修复进度条拖动与多源并发更新检查

- **全板块单句精细切分 + 恢复完整准确中文翻译**：
  - 取消 `AiApiClient.polishAndTranslateBatch()` 中的 `≤ 18 字` 精简意译限制，恢复完整、忠实、准确的简体中文翻译，并将 `max_tokens` 放宽至最高 `3200`；
  - `AudioSliceTranscriber.podcastAsr` 停顿阈值收紧至 `0.35s`、上限 `4.2s`，并在流式循环中增加实时时长护栏（满 `3.2s` 遇微低谷断句、`4.5s` 硬上限）；`TranscriptSegmentMerger` 合并上限收紧至 `4.2s`；
  - 新增纯 Kotlin `MultiSentenceSplitter`（含缩写保护与中英句数严格 1 对 1 校验），在润色翻译后将仍含多句的段落按比例二次拆分成单句并吸附到波形静音谷底。
- **修复波形与全屏歌词进度条拖动不改变音频**：
  - `GlobalMiniPlayer.SymmetricWaveformScrubber` 与 `FullScreenLyricsSheet` 改为拖动时 60fps 实时预览进度与时间、松手（或点按）一次性精准跳转，使用 `rememberUpdatedState` 消除旧时长闭包；
  - `EchoPlaybackService.seekInternal()` 增加 `seekEpoch` 校验，跳转瞬间取消 `companionJob` / `sandwichJob` / `preSynthJob`、停掉当前中文语音并同步新句子索引，防止旧伴读 `finally` 块把播放位置拉回原位。
- **检查更新改为多源并发取最高版本**：
  - `AppUpdateManager.checkForUpdate()` 并发请求 `raw.githubusercontent.com`、`ghproxy.net`、`gh.catmak.name` 全部实时源，通过 `selectNewest()` 取版本号最高者，彻底消除单一代理 4 小时缓存导致的误报。

---

## [2.2.4] - 2026-12-31

### 短句利落伴听、MultiTTS 直调熔断与整屏大字双语字幕页

- **MultiTTS 轻量串行直调 + 智能预合成熔断**：
  - 去掉优先白等 8s 的 `synthesizeToFile`，改为与系统设置试听一致的串行 `speak()` 直调（`startTimeoutMs = 2.5s`）；
  - 首次 `2.5s` 试探 `synthesizeToFile` 预合成，若失败即熔断不再拖慢引擎；设置页外部引擎按钮改为动态显示当前引擎名。
- **短句节奏（`0.45s` 停顿 / `5.5s` 上限）+ 精简口语中文（`≤ 18 字`）**：
  - 新增播客专用 `podcastAsr` 单例与 `TranscriptSegmentMerger` 6.5s 上限，告别干等 12 秒才吐一大段；
  - `AiApiClient.polishAndTranslateBatch()` 改为严格 18 字以内的口语核心意译，1.5~2 秒念完节奏利落。
- **清爽单句悬浮卡 + 全屏大字双语字幕页（`FullScreenLyricsSheet`）**：
  - 删除悬浮卡标题下重复的蓝色中文两行；悬浮卡改为完整展示当前 1 句英/中（不截断 `...`）；
  - 点字幕卡一键展开整屏宽松双语滚动歌词页（当前句 `19sp/16sp` 高亮居中、点击跳播、支持直接切中英/纯英与三明治）。

---

## [2.2.3] - 2026-12-31

### 彻底消灭更新检查 12 小时 CDN 缓存延迟

- **实时源优先（`AppUpdateManager`）**：
  - 将检查顺序改为优先访问实时 `latest.json`（`gh.catmak.name` 镜像 → `raw.githubusercontent.com` → `ghproxy.net`），彻底告别 `jsDelivr` 默认 `s-maxage=43200`（12 小时）缓存延迟；
  - 实时源全部不可达时再回退 `jsDelivr` CDN 与 GitHub Releases API，并在兜底源中取版本号最高者。

---

## [2.2.2] - 2026-12-31

### 方案 A 完整版：MultiTTS 专属修复、预合成零卡顿、静音谷底吸附与瞬切不卡死

- **MultiTTS 专属根治（针对常驻外置引擎用户）**：
  - 绑定 MultiTTS 时不再强覆 `setLanguage` / `AudioAttributes`，保护内部选定的郭德纲等自定义音色槽位；
  - 优先走 `synthesizeToFile()` + 本进程 `MediaPlayer` 播放，彻底绕过跨进程 TTS 音频通道与 `AudioFocus` 冲突；
  - `speak()` 兜底通路增加 `Bundle` 参数、`onStart` 跟踪与 `isSpeaking` 轮询防漏发 `onDone`，伴读首响限时 3.5s 异常自动秒切 Edge / Kokoro 防哑巴。
- **全引擎提前 2 句后台预合成（告别中文停顿卡顿）**：
  - 英文播放期间，后台串行提前合成当前句与下一句中文（支持 MultiTTS / Edge / Kokoro，有界 LRU 6 文件 < 1 MB）；命中预合成文件 **< 30ms 直接开口**。
- **连续流式识别 + 波形静音谷底吸附 + AI 上下文润色翻译**：
  - 废弃会拦腰切词的 32s 窗口 / 2.5s 频繁重置，改为全程连续流式解码（峰值内存降到 < 4 MB）；
  - 新增 `TranscriptSegmentMerger` 合并 `< 4` 词孤立碎句，新增 `SilenceValleySnapper` 将相邻句边界吸附到 `±360ms` 内能量最低的真实换气静音谷底；
  - 修复倒置的翻译优先级：有 API Key 时优先调用 `AiApiClient.polishAndTranslateBatch()` 同步修复 ASR 标点/大小写/同音误识并输出地道中文。
- **瞬切纯英/中英不卡死 + 下一句精准归位 + 严格双语门禁**：
  - `companionJob` 增加 `try/finally` 保证取消后必恢复 `mp.start()`；切纯英 `< 50ms` 瞬切恢复播放；念完中文后精确校验 `seekTo(nextSeg.startMs)` 防止缓冲漂移吃掉下一句开头；
  - 严格门禁：未完全缓存好绝不亮起「中英」（取消半途热注入假象），点击即弹回纯英并提示。
- **双语歌词高亮 & 一键重生成**：
  - `MiniPlayerLyricsBox` 当前句增加柔和圆角高亮底衬、高对比英中字号并收窄上下渐隐遮罩；
  - 详情页已有字幕的本地音频顶部新增极简「重生成双语」按钮，一键刷新旧碎句。

---

## [2.2.1] - 2026-12-31

### 一键缓存同步生成中英伴读 & 音乐软件级双语实时字幕

- **一站式后台管线（`EpisodeCachePipeline`）**：
  - 点击播客缓存按钮后，自动连续完成「下载 MP3（0%–35%）→ VAD 静音切句 + 批量翻译生成精准双语（35%–100%）→ 每 10 句实时落盘 Room 并热注入播放器」，切页面不中断；
  - 无 API Key 且未下过 ML Kit 翻译包时自动触发首次静默下载；
  - 旧版已缓存但缺双语的单集显示橙色 ✨，点一下自动补齐双语；RSS 列表点播放自动优先走已缓存的本地双语条目。
- **修复双语真值不同步 & 自动弹回纯英提示**：
  - 修复 `EchoPlaybackService` 在无双语字幕时仍强行亮着「中英」、以及 `updateLiveTranscript()` 漏更 `hasBilingualTranscript` 的 Bug；
  - 修复断点续播时未同步 `lastCompanionSegIdx`、`speakChineseHelper` 未切 `Dispatchers.IO`；
  - 未缓存双语时点击「中英 / 中英伴听」强制弹回纯英并给予明确提示（若正在后台生成则报进度，若未缓存则弹窗引导一键缓存并生成）。
- **悬浮播放器双语实时字幕（`MiniPlayerLyricsBox`）**：
  - 收起态微条在播放中滚动展示当前句实时字幕；
  - 展开态内置上下渐变淡出的双语滚动歌词视窗，自动居中高亮当前英/中句子，点击任意一句直接跳转播放。

---

## [2.2.0] - 2026-12-31

### 瘦身分发、长期留存体验与分享友好大版本

- **离线语音包外置瘦身（APK 314 MB → 109.7 MB，直降 65%）**：
  - 将 `asr-en`（36.5 MB）与 `kokoro-multi`（126.9 MB）抽离为独立 GitHub Release `models-v1`，新增 `OfflineModelManager` 与 `OfflineModelDialog` 支持首次按需下载、防 Zip Slip 安全解压与下载完成热加载。
  - **老用户平滑无感**：沿用既有 `.ready_kokoro_multi_v1_0` 标记，从 `v2.1.1` 覆盖升级无需重下 127 MB 语音包。
- **HTTP `Range` 断点续传 + 诊断摘要**：
  - `AppUpdateManager` 抽出通用断点续传下载器（APK 更新与离线模型包共用），遇断网保留 `.part`，重试直接续传；崩溃弹窗与设置页支持一键复制设备与模型诊断信息。
- **单集精确断点续播 & 播客星标置顶**：
  - 新增 `PlaybackPositionStore`（LRU 上限 100 条），播放每 8 秒及暂停/停止时自动保存进度，下次进入自动续播并轻提示「已从 MM:SS 续播」，列表副标题标出续播时间，播完自动清除。
  - 播客封面左上角新增轻量星标按钮，收藏节目自动置顶于当前分类最前。
- **未缓存播客「中英伴听」一键引导**：
  - 在尚未缓存双语字幕的在线单集点击「中英 / 中英伴听」时，弹出轻量引导弹窗（一键缓存本集并直跳详情页生成精准双语）。
- **零云端本地一键备份 / 换机恢复**：
  - 新增 `LocalBackupManager`，通过系统 SAF 一键导出/恢复 `.zip`（含 WAL checkpoint 后的 Room 数据库、DataStore 设置与拍立得照片，恢复前校验 SQLite 文件头并防路径穿越）。
- **通勤 2 分钟「盲听复习」+ 拍立得小组件智能轮播**：
  - 现有 FSRS 个人复盘弹窗右上角新增 `盲听模式` 切换胶囊（`AudioReviewPanel`），自动循环「读英文 → 2s 回想 → 读中文 → 英文巩固 → 下一条」。
  - `PolaroidWidget` 桌面小组件改为每 4 小时自动轮播 1~7 天内或已到期需要回顾的拍立得生词，并标示 `回顾 · MMM dd`。
- **极简设置页收口 & 阿里云百炼直达链接**：
  - API Key 行下方新增「获取阿里云百炼 Key ↗」直达链接；将「离线语音包 / 本地备份 / 检查更新 / 复制诊断」全部紧凑收纳进底部单一 `ABOUT` 分组卡片（`SettingsAboutSection`）。
- **签名密钥私有备份**：已将 `debug.keystore` 独立备份至私人 GitHub 仓库 `EchoFlow-keystore-backup`（`PRIVATE`）。

---

## [2.1.1] - 2026-12-31

### 零成本应用内检查更新（客户端直接原地升级）

- **CDN 元数据 + 可热切镜像下载**：
  - 客户端每 24 小时静默检查一次仓库根目录 [`latest.json`](./latest.json)（优先走 `cdn.jsdelivr.net` / `gcore.jsdelivr.net` / `fastly.jsdelivr.net` 国内直连加速节点，失败自动回退 GitHub Releases API）；
  - `mirrorPrefixes` 随 `latest.json` 远程下发，后续若有公共镜像失效，只需修改 `latest.json` 即可为所有老版本客户端热修复下载线路，无需重新发包。
- **流式进度条下载 + 安全校验 + 无损覆盖安装**：
  - 设置页底部新增「检查更新」入口，更新弹窗展示版本号、包体积与更新说明，支持「立即更新 / 稍后 / 忽略此版」及「浏览器下载 / 复制链接」兜底；
  - 流式写入 `cacheDir/updates/`，实时校验 HTTP 状态码、非 HTML 响应、`PK` ZIP 文件头与字节长度；支持授权「允许安装此来源应用」返回后自动续装（不重复下载）；
  - 保持与历史版本一致的签名密钥，覆盖安装完整保留词库、统计与全部设置；应用启动时自动清理已安装或过期的旧 APK 与 `.part` 残留。
- **单元测试**：新增 `AppUpdateManagerTest.kt` 覆盖版本号语义化比较、`latest.json` 与 GitHub Release JSON 解析及镜像候选 URL 规范化。

---

## [2.1.0] - 2026-12-31

### 精准离线伴读、6 大鲜明板块、控制中心媒体卡与实时字幕升级

- **精准离线中英伴读（VAD 静音谷底切句 + 批量上下文翻译 + 永久存库）**：
  - 移除旧版易错位、拦腰截断单词的在线 14s 实时乱切逻辑。
  - 新增 `VadSentenceChunker`（40ms 滑窗 RMS 动态阈值定位说话人换气静音谷底）与 `AudioSliceTranscriber.prepareBilingualTranscript()`（32s 流式低内存解码 + 真实 `MediaCodec` 帧时间戳 + `AiApiClient.translateBatch()` 上下文批量翻译，每 10 句实时写入 Room 并热更新播放服务）。
  - 在线流默认纯英流畅听（不乱切），本地缓存后点「生成精准双语」即可开启 `50ms` 高精度逐句伴听；三明治救场继续保持在线/离线双可用。
- **修复 MultiTTS 外部引擎唤醒**：
  - 将 `AudioAttributes` 与 `UtteranceProgressListener` 移入 `OnInitListener(SUCCESS)` 回调内（并防止同步回调竞态），兼容 ColorOS / OriginOS 等定制系统；
  - 冷启动等待上限增至 `6s`（期间显示「唤醒中…」且不中途重建杀进程），试听失败时直接提示精确原因与状态码。
- **系统下拉控制中心 + 通知栏媒体卡片 + 锁屏自动续播**：
  - Android 13+ 首次播放自动动态申请 `POST_NOTIFICATIONS` 通知权限；
  - 媒体通知补齐 `VISIBILITY_PUBLIC`、`CATEGORY_TRANSPORT` 与渐变月相封面图，完整显示在系统控制中心、通知栏与锁屏；
  - 接入 `PARTIAL_WAKE_LOCK` 并修复详情页 / 本地已存列表覆盖播放队列的 Bug，播完一集自动无缝续播下一集。
- **6 大鲜明播客板块 + 前台自动重探 + 4 态缓存进度环**：
  - 新增置顶 **`入门慢听`** 板块（零基础 A1 慢速学习向）；重做 **`脱口秀`** 为真正有现场笑声与爆梗的喜剧节目（`Wait Wait... Don't Tell Me!`、`SmartLess`、`Comedy Bang Bang`、`Conan`）；科技新增 `Waveform (MKBHD)`，故事新增 `99% Invisible`；
  - 全 6 大板块补齐海外独家源（`VOA Learning English`、`BBC The English We Speak`、`BBC Global News`、`No Such Thing As A Fish`、`Lex Fridman`、`This American Life`），监听 `ON_RESUME` 切回前台自动重探网络解锁；
  - 单集缓存按钮升级为 4 态可视（未缓存云朵 / 实时百分比圆环 / 绿色已存勾选直开离线 / 失败重试）。
- **实时字幕 3 项升级**：
  - 顶部及悬浮窗提供极简**单个按钮一键切换 `双语` ⇄ `纯英`**（纯英模式直接跳过翻译，零耗时零费用）；
  - 展开悬浮窗彻底根治乱跳（固定 `minLines`、移除 `setTextIsSelectable`、仅靠近底部时平滑 `scrollTo` 跟底不抢焦点）；
  - 录制中停止改为**「停止」（不保存，自动删临时 WAV）**与**「保存入库」**并排双钮，不再强制污染精听库。
- **精简界面 & 丝滑悬浮播放器**：
  - 删除「杂志纸感」首页主题及设置项，收敛为默认光晕融合（保留亮/暗圆形扩散切换）；
  - 全局悬浮播放器重构为单一 `AnimatedContent` + 弹簧形变动画 + 遮罩平滑淡入淡出 + 向下轻滑收起手势。

---

## [2.0.1] - 2026-12-30

### 伴听重构 & 中文三引擎语音升级

- **中文语音 3 选 1（零侵权、对其他 App 零影响）**：
  - **`Edge 免费`（默认）**：内置免 Key 的微软 Edge 在线神经语音客户端（`Sec-MS-GEC v2` 算法通过黄金向量单元测试校验，国内纯零代理直连），可选晓晓 / 云希 / 晓伊 / 云扬 / 东北特色晓北，¥0 且安装包 +0 MB。
  - **`外部引擎`（定向绑定 MultiTTS）**：基于 `TextToSpeech(ctx, listener, enginePackage)` 定向绑定已安装的 MultiTTS 等第三方离线 TTS 引擎，**无需修改手机系统默认设置**，不带任何第三方音源包；配「打开 MultiTTS 换音色」与「试听」快捷按钮，兼容老版本社区 MultiTTS 返回码并在被系统冻结时自动重连降级。
  - **`内置离线`**：保留本地 Kokoro 中文音色兜底。
- **在线播客前瞻顺序解码中英伴听**：
  - `AudioSliceTranscriber` 中的 `SherpaStreamingAsr` 升级为 `Mutex` 保护的**常驻单例**（零重复冷加载），新增 `transcribeLookaheadSentences()` 从头顺序解码并按静音端点切出带真实时间戳的完整句子。
  - `EchoPlaybackService` 接入 12 秒前瞻管道与翻译缓存（回听 0 重复计费），彻底修复旧版 `160ms` 窄窗口漏句 Bug 与暂停时未停掉 Kokoro 中文语音的 Bug；内置示例文稿同步支持中英交替伴听。
- **清理 404 死链 & 重标 14 档零代理实测直连播客源**：
  - 移除实测返回 404 / SSL EOF 的 3 个 `feed.cri.cn`、`HBR` 与不稳定 `Melding 46`，按纯零代理实测结果补入并重标 `All Ears English`、`Espresso English`、`NPR Up First / Planet Money / Life Kit / Short Wave`、`Conan Needs A Friend`、`Hard Fork`、`Business Skills 360`、`Curious Minds`、`Speak English Now`、`CGTN Round Table / Deep Dive / Forbidden City`、`My China Story` 等 **14 档直连源**（5 大分类全覆盖）。
- **防卡死起播 + 播放键物理反馈 + 拍照防遮挡 + 尾音截断修复**：
  - 远端播客自动解包追踪重定向、带 `User-Agent`、`12s` 硬超时防假死；起播延迟 `1.2s` 后再做增量流式缓冲，不再抢占首帧带宽。
  - 全局悬浮播放器与随身听列表播放键统一补齐 `pressScale` 按压缩放、触觉反馈与 `isLoading` 缓冲转圈。
  - 切到「识物」页时自动隐藏悬浮播放器，彻底告别遮挡气泡词卡与快门按钮。
  - 修复 `TtsSpeaker.playPcmChunked()` 尾音被 `pause()+flush()` 掐断的 Bug：正常播完追加 `140ms` 静音垫尾并等待硬件播放头播完最后一帧后再释放。

---

## [2.0.0] - 2026-12-30

### 体验重构版 · 月相/晨曦悬浮播放器、双模式伴听、快拍识物与直连播客

- **全局常驻悬浮播放器（暗色月相 / 亮色晨曦暖日）**：
  - 移除「随身听」页内旧黑条播放器，升级为跨页面常驻悬浮微条；轻点就地展开为 **Soundscape 对称光波进度条**（支持点按与拖动跳转）与天体相位球（暗色随进度盈亏的发光月相 / 亮色随进度升起的晨曦暖日）。
  - 精简界面冗余小字说明，并**折叠保留 `DetentSpeedSlider` 自由倍速控制**（点击倍速胶囊随时展开精调）。
- **双模式极简听音 + 三明治救场根治**：
  - 播放模式简化为默认 **`中英伴听`**（英文原句 → 柔和停顿 → Kokoro 离线中文播报 → 下一句，已缓存 RSS MP3 支持实时切片转写翻译）与 **`纯英精听`**。
  - 彻底修复耳机「三明治救场」跳回 `00:00` 与慢速被截断问题：始终读取实时 `mp.currentPosition`、完整等待 `duration / 0.75f`；远端播客播放时自动后台静默缓存到 `filesDir/podcasts/bg_cache_<hash>.mp3`。
- **国内直连优先 + 自动探活全球播客库**：
  - 精选实测可用国内直连源（CRI `China Drive`、`News & Reports`、`The Sound Stage`、CGTN `Round Table China`、Melding `World Today`）并修复失效海外 RSS（`Culips`、`Espresso English`、`BBC 6 Minute English` 等），内置 `podtrac` 等追踪重定向解包还原直链。
  - 后台 `1.8s` 自动探活 `probeGlobalReachable()`：无代理时自动将直连源置顶并对海外源轻标 `需加速`；设置页高级折叠区新增可选 `播客中转` URL。
- **3 档听力难度独立分层**：
  - 设置页新增 **`入门慢速 | 日常进阶 | 原声母语`**（与 5 大内容分类正交解耦），AI 双人播客按「话题 × 难度」生成，播客列表按当前难度智能排序。
- **拍照识物提速 2–3 秒 + 截断容错**：
  - 压缩 API 上传图为 `640px / 70%`（保留 `1080px / 82%` 高清展示图），移除同步 `Palette` 取色阻塞；精简首轮 Prompt（3–4 个物体、`max_tokens = 1024`、`response_format: json_object` 带 400 自动回退）。
  - `VisionResponseParser` 支持截断 JSON 抢救解析已闭合词条；点击词泡时懒加载例句并写入 Room。
- **字节码安全**：新增 `GlobalMiniPlayer.kt` 严格拆分为 5 个轻量低寄存器组件，避免 ART 256 寄存器 `VerifyError`。

---

## [1.8.1] - 2026-12-30

### 审美定型 & 全链路稳定版

- **双首页风格自由切换**：设置页支持即时切换 **沉浸光晕融合流（`AURORA`，默认）** 与 **静谧杂志纸感流（`EDITORIAL`）**，浅白 / 深黑 `2×2` 全联动（状态栏穿透、底部浮动 Dock、弹窗底色同步变化）。
- **Circular Reveal 圆形扩散主题切换**：首页右上角新增亮/暗一键切换圆钮，基于 Compose GPU `rememberGraphicsLayer()` 离屏录制从按钮精确圆心丝滑扩散揭开新主题，彻底避免 Hardware Bitmap 抓屏失败与首帧闪烁；同步联动系统状态栏与导航栏明暗图标。
- **晨雾清透光晕新图标**：按 Android Adaptive Icon `72×72` 可见安全区 1:1 落地，采用柔晴蓝 + 暖晨桃 + 冰雾蓝光晕底板与钴蓝/冰白交织双流线，与首页视觉同源。
- **首页「拍物识词」视觉融合**：方案 A 改为与左侧「今日听懂」同款的通透轻玻璃卡片 + `56dp` 微缩图；方案 B 改为 Kinfolk 留白相纸框。
- **拍照识物 X/Y 坐标颠倒根治**：Prompt 改为显式键名 `"point": {"x", "y"}`（0..1000），兼容对象型 `bbox` 与 `0..1` 小数坐标，非 Gemini 模型兜底数组自动按 `[xmin, ymin, xmax, ymax]` 解析。
- **气泡精准指向与防遮挡**：升级 `BubbleLayoutSolver` 为按词泡真实宽度的 12 轮联合松弛（词泡↔词泡 + 词泡↔全部锚点）；加入 `1/2/3…` 序号圆标、顶层永不被挡的可点击靶点、双层高对比引导线与选中高亮/其余柔和淡出。
- **稳定性修复**：
  - 将 `RecordingDetailScreen` 拆分为 5 个轻量组件与 2 个独立 `suspend` 辅助函数，根治单函数字节码寄存器超过 256 导致的 `VerifyError` 闪退（经 `dexdump` 校验全库无超过 235 的方法）。
  - 修复设置页「双人播客搭档 A / B」按旧连续下标轮换导致的音色越界问题，修正标题文案为 14 个精选英文音色。

---

## [1.5.0] - 2026-12-30

### 离线双语神经音色 & 播客体验大升级

- **双语离线神经语音包**：升级至 `kokoro-int8-multi-lang-v1_0`（内置 14 个精选英音/美音 + 8 个自然中文人声，彻底告别机器人朗读），支持设置页点击即试听。
- **修复多点发声卡顿与重叠**：`TtsSpeaker` 引入原子 `generationId`、`synthMutex` 串行合成、本地 `AudioTrack` 生命周期隔离、4 线程推理与 8 MB 有界 PCM 缓存，点击气泡/例句响应更跟手。
- **耳机三明治中文朗读**：三明治救场第二步支持直接用离线中文神经音色朗读译文；无文稿的 RSS 单集并行调用 `AudioSliceTranscriber` 解码切片转写并翻译。
- **真实杂志风封面 3D 轮播**：升级 Kinfolk / Monocle / Bloomberg-BBC 三套排版封面与左侧装订压痕，自动拉取 Apple Podcasts 高清封面图。
- **点击即听与内存卫生**：记录已听期数（上限 300 条）、未听优先排序与自动连播队列；新增 `StorageHygieneManager` 后台维护 `podcasts/` 目录 **300 MB 硬上限**（优先清理已听/最旧缓存，永不触碰照片/词库/统计）。
- **核心效率补齐**：
  - 实时字幕悬浮窗与详情页支持**一键复制全部文本**。
  - 新增**全历史累计听懂总时长**统计与 8 周热力图（纯本地保存，无云端账号）。
  - 设置页支持**粘贴 API Key 一键自动匹配**文本/视觉/听音模型及 404 运行时自愈重试。
  - 所有已保存的表达、音频、抓句、照片与记忆均支持**长按删除**。
  - 首次打开应用弹窗引导配置 API Key（关闭后永久不再打扰）。

---

## [1.0.0] - 2026-12-29

### 核心学习闭环初版

- 搭建 Android 原生 Jetpack Compose + Material 3 + Room + DataStore 架构。
- 集成 `sherpa-onnx` 离线英文流式语音识别（`Zipformer-EN 20M int8`）与 ML Kit 离线英译中。
- 落地四大核心模块与后台能力：
  - **今日首页**：Echo FM 播放、FSRS 复习卡片流、诚实播放计时。
  - **随身听**：多分类母语播客 RSS 拉取、本地音频导入与双人 AI 播客合成。
  - **口语老友**：多角色人设、中英夹杂救场对话与个性化记忆库。
  - **拍照识物**：CameraX 全屏取景、相册选图、原地流光扫描与例句朗读。
- 实现系统内录 / 麦克风实时双语字幕悬浮窗、`MediaSession` 锁屏与蓝牙耳机控制，以及 Jetpack Glance 桌面小组件。
