package com.echoflow.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.BuildConfig
import com.echoflow.app.data.audio.ChineseVoiceSpeaker
import com.echoflow.app.data.audio.EdgeChineseVoice
import com.echoflow.app.data.audio.EdgeTtsClient
import com.echoflow.app.data.audio.KokoroChineseVoice
import com.echoflow.app.data.audio.KokoroVoice
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.local.ApiUsageEntity
import com.echoflow.app.data.local.EchoDatabase
import com.echoflow.app.data.local.StorageHygieneManager
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.remote.ApiCostEstimator
import com.echoflow.app.data.settings.ApiPreset
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.ChineseTtsEngine
import com.echoflow.app.data.settings.ListeningLevel
import com.echoflow.app.data.settings.SettingsRepository
import com.echoflow.app.data.update.AppUpdateManager
import com.echoflow.app.data.update.UpdateInfo
import com.echoflow.app.ui.components.AppleInsetTextFieldRow
import com.echoflow.app.ui.components.AppleSegmentedControl
import com.echoflow.app.ui.components.BloomingToggle
import com.echoflow.app.ui.components.DetentSpeedSlider
import com.echoflow.app.ui.components.EdgeFadingLazyRow
import com.echoflow.app.ui.components.InsetDivider
import com.echoflow.app.ui.components.InsetGroupedSection
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    settings: AppSettings,
    monthlyUsage: List<ApiUsageEntity>,
    settingsRepo: SettingsRepository,
    apiClient: AiApiClient,
    tts: TtsSpeaker,
    onFoundUpdate: (UpdateInfo) -> Unit,
    onBack: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = EchoTheme.colors
    val scope = rememberCoroutineScope()
    var cacheBytes by remember { mutableStateOf(StorageHygieneManager.calculateAudioCacheBytes(context)) }
    val isSpeaking by tts.isSpeaking.collectAsState()
    val isPreparing by tts.isPreparing.collectAsState()
    val playingId by tts.currentPlayingId.collectAsState()

    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var apiKey by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var textBaseUrl by remember(settings.textBaseUrl) { mutableStateOf(settings.textBaseUrl) }
    var textApiKey by remember(settings.textApiKey) { mutableStateOf(settings.textApiKey) }
    var textModel by remember(settings.textModel) { mutableStateOf(settings.textModel) }
    var visionModel by remember(settings.visionModel) { mutableStateOf(settings.visionModel) }
    var audioModel by remember(settings.audioModel) { mutableStateOf(settings.audioModel) }
    var podcastTopic by remember(settings.podcastTopic) { mutableStateOf(settings.podcastTopic) }
    var podcastProxyUrl by remember(settings.podcastProxyUrl) { mutableStateOf(settings.podcastProxyUrl) }
    var showKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<String?>(null) }

    var autoMatching by remember { mutableStateOf(false) }
    var showAdvancedModels by remember { mutableStateOf(false) }

    LaunchedEffect(settings.apiPreset) {
        baseUrl = settings.baseUrl
        textModel = settings.textModel
        visionModel = settings.visionModel
        audioModel = settings.audioModel
    }

    val totalCalls = monthlyUsage.size
    val totalFen = monthlyUsage.sumOf { it.estimatedFen }
    val totalTokens = monthlyUsage.sumOf { it.inputTokens + it.outputTokens }

    Column(modifier = Modifier.fillMaxSize().background(colors.canvas)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = colors.ink)
            }
            Text("设置与音色工作室", color = colors.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // Budget monitor
            InsetGroupedSection(header = "MONTHLY API USAGE") {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Text(
                            text = ApiCostEstimator.formatYuanFromFen(totalFen),
                            color = colors.ink,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "$totalCalls 次 · ${totalTokens / 1000}k tok",
                            color = colors.muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            // Kokoro-82M 14-Voice Studio Picker + Dual-Host pairing
            InsetGroupedSection(header = "VOICE STUDIO · 14 KOKORO NEURAL VOICES") {
                Column(modifier = Modifier.padding(vertical = 16.dp)) {
                    val previewVoiceName = remember(playingId) {
                        if (playingId?.startsWith("preview_") == true) {
                            val sid = playingId?.removePrefix("preview_")?.toIntOrNull()
                            sid?.let { KokoroVoice.fromSid(it).displayName }
                        } else null
                    }
                    val statusHint = when {
                        isPreparing && playingId?.startsWith("preview") == true -> "正在加载音色（首次约 2 秒）..."
                        isSpeaking && previewVoiceName != null -> "正在试听 $previewVoiceName · 再次点击停止"
                        else -> "点击试听并设为主音色"
                    }
                    Text(
                        text = statusHint,
                        color = if (isSpeaking && previewVoiceName != null || isPreparing) colors.cobalt else colors.muted,
                        fontSize = 12.sp,
                        fontWeight = if (isSpeaking && previewVoiceName != null) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    EdgeFadingLazyRow(contentPadding = PaddingValues(horizontal = 16.dp)) {
                        items(KokoroVoice.entries) { voice ->
                            val selected = settings.voiceId == voice.sid
                            val cardPreviewId = "preview_${voice.sid}"
                            val thisPlaying = isSpeaking && playingId == cardPreviewId
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) colors.ink else colors.surfaceSubtle)
                                    .border(
                                        width = if (thisPlaying) 1.2.dp else 0.dp,
                                        color = if (thisPlaying) colors.cobalt else androidx.compose.ui.graphics.Color.Transparent,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                    .clickable {
                                        if (thisPlaying) {
                                            tts.stop()
                                        } else {
                                            scope.launch { settingsRepo.setVoiceId(voice.sid) }
                                            tts.speak(
                                                text = voice.sampleLine,
                                                rateOverride = settings.ttsSpeed,
                                                playingId = cardPreviewId,
                                                speakerIdOverride = voice.sid
                                            )
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column {
                                    Text(
                                        text = voice.displayName,
                                        color = if (selected) colors.canvas else colors.ink,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "${voice.accent}·${voice.gender}",
                                        color = if (selected) colors.canvas.copy(alpha = 0.72f) else colors.muted,
                                        fontSize = 11.5.sp
                                    )
                                }
                                Icon(
                                    imageVector = if (thisPlaying) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = if (thisPlaying) "停止试听" else "试听",
                                    tint = when {
                                        thisPlaying -> colors.cobalt
                                        selected -> colors.canvas.copy(alpha = 0.9f)
                                        else -> colors.muted
                                    },
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    InsetDivider()
                    Spacer(modifier = Modifier.height(12.dp))

                    ChineseVoicePickerSection(
                        settings = settings,
                        settingsRepo = settingsRepo,
                        tts = tts,
                        onShowToast = onShowToast
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    InsetDivider()
                    Spacer(modifier = Modifier.height(12.dp))

                    val hostA = KokoroVoice.fromSid(settings.podcastHostAId)
                    val hostB = KokoroVoice.fromSid(settings.podcastHostBId)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("双人播客搭档", color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 38.dp)
                                    .clip(CircleShape)
                                    .background(colors.accentSoft)
                                    .clickable {
                                        val list = KokoroVoice.entries
                                        val nextVoice = list[(list.indexOfFirst { it.sid == settings.podcastHostAId }.coerceAtLeast(0) + 1) % list.size]
                                        scope.launch { settingsRepo.setPodcastHosts(nextVoice.sid, settings.podcastHostBId) }
                                        tts.speak(
                                            text = "Host A is now ${nextVoice.displayName}.",
                                            rateOverride = settings.ttsSpeed,
                                            playingId = "preview_host_a",
                                            speakerIdOverride = nextVoice.sid
                                        )
                                    }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "A: ${hostA.displayName}",
                                    color = colors.cobalt,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 38.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceSubtle)
                                    .clickable {
                                        val list = KokoroVoice.entries
                                        val nextVoice = list[(list.indexOfFirst { it.sid == settings.podcastHostBId }.coerceAtLeast(0) + 1) % list.size]
                                        scope.launch { settingsRepo.setPodcastHosts(settings.podcastHostAId, nextVoice.sid) }
                                        tts.speak(
                                            text = "And I am ${nextVoice.displayName}.",
                                            rateOverride = settings.ttsSpeed,
                                            playingId = "preview_host_b",
                                            speakerIdOverride = nextVoice.sid
                                        )
                                    }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "B: ${hostB.displayName}",
                                    color = colors.ink,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    InsetDivider()
                    AppleInsetTextFieldRow(
                        label = "播客话题",
                        value = podcastTopic,
                        onValueChange = {
                            podcastTopic = it
                            scope.launch { settingsRepo.setPodcastTopic(it) }
                        },
                        placeholder = "如：日常闲聊 / 新闻简报"
                    )
                }
            }

            // API Presets
            InsetGroupedSection(header = "MODEL PRESETS") {
                ApiPreset.entries.forEachIndexed { idx, preset ->
                    val selected = settings.apiPreset == preset.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { scope.launch { settingsRepo.applyPreset(preset) } }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(preset.label, color = colors.ink, fontSize = 14.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                        if (selected) Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(colors.cobalt))
                    }
                    if (idx < ApiPreset.entries.lastIndex) InsetDivider()
                }
            }

            // API Credentials as clean iOS borderless Inset Form Rows + Auto-Fetch Models
            InsetGroupedSection(header = "API CONNECTION") {
                Column {
                    AppleInsetTextFieldRow(label = "Base URL", value = baseUrl, onValueChange = { baseUrl = it }, placeholder = "https://...")
                    InsetDivider(indentStart = 16.dp)
                    AppleInsetTextFieldRow(
                        label = "API Key",
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        placeholder = "sk-...",
                        isPassword = true,
                        showPassword = showKey,
                        onTogglePassword = { showKey = !showKey }
                    )
                    if (settings.apiPreset == ApiPreset.HYBRID_DS.id) {
                        InsetDivider(indentStart = 16.dp)
                        AppleInsetTextFieldRow(label = "DS URL", value = textBaseUrl, onValueChange = { textBaseUrl = it }, placeholder = "DeepSeek Base URL")
                        InsetDivider(indentStart = 16.dp)
                        AppleInsetTextFieldRow(label = "DS Key", value = textApiKey, onValueChange = { textApiKey = it }, placeholder = "sk-...", isPassword = true)
                    }
                    InsetDivider(indentStart = 0.dp)

                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "当前模型：文本 $textModel · 识物 $visionModel · 听音 $audioModel",
                            color = colors.subtleInk,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                modifier = Modifier
                                    .weight(1.35f)
                                    .height(44.dp)
                                    .clip(CircleShape)
                                    .background(colors.ink)
                                    .clickable(enabled = !autoMatching && !testing) {
                                        scope.launch {
                                            autoMatching = true
                                            testMessage = null
                                            val matchRes = apiClient.autoConfigureModels(
                                                baseUrl = baseUrl,
                                                apiKey = apiKey,
                                                textBaseUrl = textBaseUrl,
                                                textApiKey = textApiKey,
                                                isHybrid = settings.apiPreset == ApiPreset.HYBRID_DS.id,
                                                fallbackText = textModel,
                                                fallbackVision = visionModel,
                                                fallbackAudio = audioModel
                                            )
                                            matchRes.fold(
                                                onSuccess = { picked ->
                                                    textModel = picked.textModel
                                                    visionModel = picked.visionModel
                                                    audioModel = picked.audioModel
                                                    settingsRepo.updateConnection(
                                                        baseUrl = baseUrl,
                                                        apiKey = apiKey,
                                                        textBaseUrl = textBaseUrl,
                                                        textApiKey = textApiKey,
                                                        textModel = picked.textModel,
                                                        visionModel = picked.visionModel,
                                                        audioModel = picked.audioModel
                                                    )
                                                    val draft = settings.copy(
                                                        baseUrl = baseUrl,
                                                        apiKey = apiKey,
                                                        textBaseUrl = textBaseUrl,
                                                        textApiKey = textApiKey,
                                                        textModel = picked.textModel,
                                                        visionModel = picked.visionModel,
                                                        audioModel = picked.audioModel
                                                    )
                                                    val connRes = apiClient.testConnection(draft)
                                                    val prefix = if (picked.matchedFromServer) "已自动匹配并保存" else "已按接口默认匹配并保存"
                                                    testMessage = connRes.fold(
                                                        onSuccess = { "$prefix · $it" },
                                                        onFailure = { "$prefix（${it.message ?: "暂未连通"}）" }
                                                    )
                                                    onShowToast(prefix)
                                                },
                                                onFailure = { err ->
                                                    settingsRepo.updateConnection(baseUrl, apiKey, textBaseUrl, textApiKey, textModel, visionModel, audioModel)
                                                    testMessage = err.message ?: "自动匹配失败"
                                                    onShowToast(err.message ?: "自动匹配失败")
                                                }
                                            )
                                            autoMatching = false
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (autoMatching) {
                                    CircularProgressIndicator(color = colors.canvas, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                } else {
                                    Text("保存并自动匹配", color = colors.canvas, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .weight(0.9f)
                                    .height(44.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceSubtle)
                                    .clickable(enabled = !testing && !autoMatching) {
                                        scope.launch {
                                            settingsRepo.updateConnection(baseUrl, apiKey, textBaseUrl, textApiKey, textModel, visionModel, audioModel)
                                            testing = true
                                            testMessage = null
                                            val draft = settings.copy(
                                                baseUrl = baseUrl, apiKey = apiKey, textBaseUrl = textBaseUrl,
                                                textApiKey = textApiKey, textModel = textModel,
                                                visionModel = visionModel, audioModel = audioModel
                                            )
                                            val res = apiClient.testConnection(draft)
                                            testing = false
                                            testMessage = res.fold(onSuccess = { it }, onFailure = { it.message ?: "连接失败" })
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (testing) CircularProgressIndicator(color = colors.cobalt, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("测试连接", color = colors.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }

                        testMessage?.let { msg ->
                            val isOk = msg.startsWith("连接成功") || msg.startsWith("已自动匹配") || msg.startsWith("已按接口默认")
                            Text(msg, color = if (isOk) colors.positive else colors.danger, fontSize = 12.sp)
                        }

                        // 折叠高级选项：仅极客用户需要时展开手动修改
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showAdvancedModels = !showAdvancedModels }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("高级：模型与中转", color = colors.muted, fontSize = 12.5.sp)
                            Icon(
                                imageVector = if (showAdvancedModels) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (showAdvancedModels) "收起" else "展开",
                                tint = colors.subtleInk,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (showAdvancedModels) {
                        InsetDivider(indentStart = 16.dp)
                        AppleInsetTextFieldRow(label = "文本模型", value = textModel, onValueChange = { textModel = it }, placeholder = "qwen-flash")
                        InsetDivider(indentStart = 16.dp)
                        AppleInsetTextFieldRow(label = "视觉模型", value = visionModel, onValueChange = { visionModel = it }, placeholder = "qwen-vl-plus")
                        InsetDivider(indentStart = 16.dp)
                        AppleInsetTextFieldRow(label = "听音模型", value = audioModel, onValueChange = { audioModel = it }, placeholder = "qwen-omni-turbo")
                        InsetDivider(indentStart = 16.dp)
                        AppleInsetTextFieldRow(
                            label = "播客中转",
                            value = podcastProxyUrl,
                            onValueChange = {
                                podcastProxyUrl = it
                                scope.launch { settingsRepo.setPodcastProxyUrl(it) }
                            },
                            placeholder = "可选 https://.../proxy"
                        )
                    }
                }
            }

            // Playback & Appearance (Apple Segmented Control + BloomingToggle!)
            InsetGroupedSection(header = "PLAYBACK & APPEARANCE") {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("听力难度", color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    val levelList = ListeningLevel.entries
                    val levelIdx = levelList.indexOfFirst { it.id == settings.listeningLevel }.coerceAtLeast(0)
                    AppleSegmentedControl(
                        options = levelList.map { it.label },
                        selectedIndex = levelIdx,
                        onSelect = { idx -> scope.launch { settingsRepo.setListeningLevel(levelList[idx]) } }
                    )
                    InsetDivider(indentStart = 0.dp)
                    DetentSpeedSlider(
                        speed = settings.ttsSpeed,
                        onSpeedChange = { s -> scope.launch { settingsRepo.setTtsSpeed(s) } }
                    )
                    InsetDivider(indentStart = 0.dp)
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("拍完自动连读单词", color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        BloomingToggle(
                            checked = settings.autoReadPhotoWords,
                            onCheckedChange = { enabled -> scope.launch { settingsRepo.setAutoReadPhotoWords(enabled) } }
                        )
                    }
                    InsetDivider(indentStart = 0.dp)
                    Text("界面主题", color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    val themeIds = listOf("SYSTEM", "LIGHT", "DARK")
                    val themeIdx = themeIds.indexOf(settings.themeMode).coerceAtLeast(0)
                    AppleSegmentedControl(
                        options = listOf("跟随系统", "极简浅白", "曜石深黑"),
                        selectedIndex = themeIdx,
                        onSelect = { idx -> scope.launch { settingsRepo.setThemeMode(themeIds[idx]) } }
                    )
                    InsetDivider(indentStart = 0.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("音频缓存（自动上限 300 MB）", color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("当前占用 ${StorageHygieneManager.formatBytes(cacheBytes)}", color = colors.muted, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
                        }
                        Box(
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceSubtle)
                                .clickable {
                                    scope.launch {
                                        val dao = EchoDatabase.getInstance(context).echoDao()
                                        val freed = StorageHygieneManager.clearAudioCache(context, dao)
                                        cacheBytes = StorageHygieneManager.calculateAudioCacheBytes(context)
                                        onShowToast("已释放 ${StorageHygieneManager.formatBytes(freed)}")
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("清理", color = colors.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            // About & Self-Update
            UpdateCheckSection(
                settingsRepo = settingsRepo,
                onFoundUpdate = onFoundUpdate,
                onShowToast = onShowToast
            )
        }
    }
}

@Composable
private fun UpdateCheckSection(
    settingsRepo: SettingsRepository,
    onFoundUpdate: (UpdateInfo) -> Unit,
    onShowToast: (String) -> Unit
) {
    val colors = EchoTheme.colors
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }

    InsetGroupedSection(header = "ABOUT") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !checking) {
                    scope.launch {
                        checking = true
                        try {
                            settingsRepo.setLastUpdateCheckMs(System.currentTimeMillis())
                            AppUpdateManager.checkForUpdate(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                                .onSuccess { info ->
                                    if (info != null) {
                                        settingsRepo.setIgnoredUpdateVersion("")
                                        onFoundUpdate(info)
                                    } else {
                                        onShowToast("当前已是最新版本（v${BuildConfig.VERSION_NAME}）")
                                    }
                                }
                                .onFailure {
                                    onShowToast("检查更新失败，请稍后重试")
                                }
                        } finally {
                            checking = false
                        }
                    }
                }
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("检查更新", color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = "当前版本 v${BuildConfig.VERSION_NAME}",
                    color = colors.muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp
                )
            }
            Box(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceSubtle)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                if (checking) {
                    CircularProgressIndicator(
                        color = colors.cobalt,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Text("检查", color = colors.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun ChineseVoicePickerSection(
    settings: AppSettings,
    settingsRepo: SettingsRepository,
    tts: TtsSpeaker,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = EchoTheme.colors
    val scope = rememberCoroutineScope()
    val speaker = remember { ChineseVoiceSpeaker(context, settings.externalTtsPackage) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { speaker.shutdown() }
    }
    val engines = remember { speaker.listInstalledEngines() }
    val multiTtsPkg = remember(engines) {
        engines.firstOrNull { (pkg, label) ->
            pkg.contains("multitts", true) || label.contains("multitts", true)
        }?.first.orEmpty()
    }
    val activeEngine = ChineseTtsEngine.fromId(settings.chineseTtsEngine)
    val engineOptions = ChineseTtsEngine.entries
    val selectedIdx = engineOptions.indexOf(activeEngine).coerceAtLeast(0)
    var testingExternal by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "中文语音",
            color = colors.muted,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            AppleSegmentedControl(
                options = engineOptions.map { it.label },
                selectedIndex = selectedIdx,
                onSelect = { idx ->
                    scope.launch { settingsRepo.setChineseTtsEngine(engineOptions[idx]) }
                }
            )
        }

        when (activeEngine) {
            ChineseTtsEngine.EDGE -> {
                EdgeFadingLazyRow(contentPadding = PaddingValues(horizontal = 16.dp)) {
                    items(EdgeChineseVoice.entries) { ev ->
                        val selected = settings.edgeChineseVoice == ev.voiceName
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) colors.ink else colors.surfaceSubtle)
                                .clickable {
                                    scope.launch {
                                        settingsRepo.setEdgeChineseVoice(ev.voiceName)
                                        val ok = EdgeTtsClient.speakBlocking(context, ev.sampleLine, ev.voiceName)
                                        if (!ok) onShowToast("当前网络暂无法连接 Edge 试听")
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column {
                                Text(
                                    text = ev.displayName,
                                    color = if (selected) colors.canvas else colors.ink,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = ev.style,
                                    color = if (selected) colors.canvas.copy(alpha = 0.72f) else colors.muted,
                                    fontSize = 11.sp
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "试听",
                                tint = if (selected) colors.canvas.copy(alpha = 0.9f) else colors.muted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            ChineseTtsEngine.EXTERNAL -> {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (engines.isNotEmpty()) {
                        EdgeFadingLazyRow(contentPadding = PaddingValues(0.dp)) {
                            items(engines) { (pkg, label) ->
                                val curPkg = settings.externalTtsPackage.ifBlank { multiTtsPkg }
                                val selected = curPkg == pkg
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (selected) colors.ink else colors.surfaceSubtle)
                                        .clickable {
                                            scope.launch { settingsRepo.setExternalTtsPackage(pkg) }
                                            speaker.reload(pkg)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) colors.canvas else colors.ink,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val targetPkg = settings.externalTtsPackage.ifBlank { multiTtsPkg }
                        Box(
                            modifier = Modifier
                                .weight(1.3f)
                                .height(40.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceSubtle)
                                .clickable {
                                    val launchPkg = targetPkg.ifBlank { "org.nobody.multitts" }
                                    val launch = context.packageManager.getLaunchIntentForPackage(launchPkg)
                                    if (launch != null) {
                                        context.startActivity(launch)
                                    } else {
                                        onShowToast("未检测到 MultiTTS，请先安装")
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("打开 MultiTTS 换音色", color = colors.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        }
                        Box(
                            modifier = Modifier
                                .weight(0.7f)
                                .height(40.dp)
                                .clip(CircleShape)
                                .background(colors.ink)
                                .clickable(enabled = !testingExternal) {
                                    scope.launch {
                                        testingExternal = true
                                        try {
                                            if (targetPkg.isNotBlank()) speaker.reload(targetPkg)
                                            val (ok, reason) = speaker.speakBlockingWithReason("放松听，刚才那句话的意思很日常。")
                                            if (!ok) onShowToast(reason ?: "外部引擎暂不可用")
                                        } finally {
                                            testingExternal = false
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (testingExternal) "唤醒中…" else "试听",
                                color = colors.canvas,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            ChineseTtsEngine.BUILTIN -> {
                EdgeFadingLazyRow(contentPadding = PaddingValues(horizontal = 16.dp)) {
                    items(KokoroChineseVoice.entries) { cv ->
                        val selected = settings.chineseVoiceId == cv.sid
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) colors.ink else colors.surfaceSubtle)
                                .clickable {
                                    scope.launch {
                                        settingsRepo.setChineseVoiceId(cv.sid)
                                        tts.speakChineseBlocking(cv.sampleLine, cv.sid)
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column {
                                Text(
                                    text = cv.displayName,
                                    color = if (selected) colors.canvas else colors.ink,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${cv.gender} · ${cv.style}",
                                    color = if (selected) colors.canvas.copy(alpha = 0.72f) else colors.muted,
                                    fontSize = 11.sp
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "试听中文",
                                tint = if (selected) colors.canvas.copy(alpha = 0.9f) else colors.muted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
