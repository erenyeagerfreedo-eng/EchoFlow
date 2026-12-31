package com.echoflow.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.echoflow.app.data.audio.SimpleVadRecorder
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.caption.LiveTranslator
import com.echoflow.app.data.local.BuddyMemoryEntity
import com.echoflow.app.data.local.DailyActivityEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.local.VocabCardEntity
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.remote.ChatTurn
import com.echoflow.app.data.remote.DemoData
import com.echoflow.app.data.remote.SpeakingReviewCard
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.BuddyPersona
import com.echoflow.app.data.settings.SettingsRepository
import com.echoflow.app.service.EchoPlaybackService
import com.echoflow.app.ui.components.AuroraStudioBackdrop
import com.echoflow.app.ui.components.BuddyChatBubbleList
import com.echoflow.app.ui.components.BuddyComposerDock
import com.echoflow.app.ui.components.BuddyDeleteMemoryDialog
import com.echoflow.app.ui.components.BuddyHeaderBar
import com.echoflow.app.ui.components.BuddyMemorySheet
import com.echoflow.app.ui.components.BuddyOrbSection
import com.echoflow.app.ui.components.BuddyReviewSection
import com.echoflow.app.ui.components.ElasticUnderlineTabs
import com.echoflow.app.ui.components.OrbState
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

private val INITIAL_GREETING = ChatTurn(
    role = "assistant",
    content = "Hey! Take your time — if a word slips your mind, just drop it in Chinese and I'll catch it. What's been on your mind today?"
)

@Composable
fun BuddySpeakScreen(
    settings: AppSettings,
    memories: List<BuddyMemoryEntity>,
    photoContext: String?,
    onPhotoContextConsumed: () -> Unit,
    dao: EchoDao,
    settingsRepo: SettingsRepository,
    apiClient: AiApiClient,
    tts: TtsSpeaker,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = EchoTheme.colors
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    val personas = remember { BuddyPersona.entries }
    val selectedPersonaIdx = personas.indexOfFirst { it.id == settings.buddyPersona }.coerceAtLeast(0)
    val currentPersona = personas[selectedPersonaIdx]

    val vadRecorder = remember { SimpleVadRecorder(context, scope) }
    val micAmp by vadRecorder.amplitude.collectAsState()
    val vadPartial by vadRecorder.partialText.collectAsState()

    DisposableEffect(Unit) {
        onDispose {
            vadRecorder.stopEarly(deliverIfSpeech = false)
            tts.setOnStateChanged {}
            tts.stop()
        }
    }

    var orbState by remember { mutableStateOf(OrbState.IDLE) }
    var inCallMode by remember { mutableStateOf(false) }
    var isSingleMicRecording by remember { mutableStateOf(false) }
    var pendingMicAction by remember { mutableStateOf("CALL") }
    var lastUserWav by remember { mutableStateOf<File?>(null) }
    var inputText by remember { mutableStateOf("") }
    var showMemorySheet by remember { mutableStateOf(false) }
    var memoryToDelete by remember { mutableStateOf<BuddyMemoryEntity?>(null) }
    var newMemoryText by remember { mutableStateOf("") }
    var activePhotoContext by remember(photoContext) { mutableStateOf(photoContext) }
    var reviewCards by remember { mutableStateOf<List<SpeakingReviewCard>>(emptyList()) }
    var showReviewStack by remember { mutableStateOf(false) }

    val turns = remember { mutableStateListOf(INITIAL_GREETING) }
    val translations = remember { mutableStateMapOf<Int, String>() }
    var hiddenTranslations by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var translatingIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }

    LaunchedEffect(photoContext) {
        if (!photoContext.isNullOrBlank()) {
            activePhotoContext = photoContext
            turns.add(ChatTurn("assistant", "Nice snapshot! I can see what you just photographed. Tell me briefly — what do you usually use most here?"))
            onPhotoContextConsumed()
        }
    }

    LaunchedEffect(turns.size) {
        if (turns.isNotEmpty()) listState.animateScrollToItem(turns.lastIndex)
    }

    lateinit var startVadTurn: (singleShot: Boolean) -> Unit

    fun speakReply(text: String) {
        EchoPlaybackService.pauseForShadowing()
        orbState = OrbState.SPEAKING
        tts.setOnStateChanged {
            scope.launch(Dispatchers.Main) {
                orbState = OrbState.IDLE
                if (inCallMode) startVadTurn(false)
            }
        }
        tts.speak(text, settings.ttsSpeed, speakerIdOverride = settings.voiceId)
    }

    fun sendMessage(text: String, savedWav: File? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        inputText = ""
        if (savedWav != null) lastUserWav = savedWav
        turns.add(ChatTurn("user", clean))
        orbState = OrbState.THINKING

        scope.launch {
            val todayKey = LocalDate.now().toString()
            val prev = dao.getActivityForDate(todayKey) ?: DailyActivityEntity(todayKey)
            dao.upsertActivity(prev.copy(spokenSentences = prev.spokenSentences + 1))

            if (!settings.hasTextKey()) {
                val fallback = "Nice start! Add your API Key in Settings for full real-time replies & Qwen-Omni voice feedback."
                turns.add(ChatTurn("assistant", fallback))
                speakReply("Nice start! Tell me a bit more about your day.")
                return@launch
            }

            val res = apiClient.chatWithBuddy(settings, turns.dropLast(1), clean, memories, currentPersona, activePhotoContext)
            res.fold(
                onSuccess = { reply ->
                    turns.add(ChatTurn("assistant", reply))
                    speakReply(reply)
                },
                onFailure = { err ->
                    orbState = OrbState.IDLE
                    inCallMode = false
                    onShowToast(err.message ?: "老友暂时没连上")
                }
            )
        }
    }

    fun handleRecordedTurn(transcript: String, wavFile: File) {
        val clean = transcript.trim()
        if (clean.isNotEmpty()) {
            sendMessage(clean, wavFile)
            return
        }
        val canUseOmni = settings.audioModel.contains("omni", ignoreCase = true) && settings.apiKey.isNotBlank()
        if (!canUseOmni) {
            onShowToast("没听清刚刚说的英文，可以再说一遍或直接打字/夹中文")
            if (inCallMode) startVadTurn(false) else orbState = OrbState.IDLE
            return
        }
        orbState = OrbState.THINKING
        scope.launch {
            val omniText = apiClient.transcribeAudioWithOmni(settings, wavFile).getOrDefault("").trim()
            if (omniText.isNotEmpty()) {
                sendMessage(omniText, wavFile)
            } else {
                onShowToast("没听清刚刚说的英文，可以再说一遍或直接打字/夹中文")
                if (inCallMode) startVadTurn(false) else orbState = OrbState.IDLE
            }
        }
    }

    startVadTurn = { singleShot ->
        EchoPlaybackService.pauseForShadowing()
        tts.setOnStateChanged {}
        tts.stop()
        orbState = OrbState.LISTENING
        isSingleMicRecording = singleShot
        vadRecorder.startTurn(
            onComplete = { res ->
                isSingleMicRecording = false
                handleRecordedTurn(res.transcript, res.wavFile)
            },
            onError = { msg ->
                isSingleMicRecording = false
                orbState = OrbState.IDLE
                if (!singleShot) inCallMode = false
                onShowToast(msg)
            }
        )
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (pendingMicAction == "CALL") {
                inCallMode = true
                startVadTurn(false)
            } else {
                inCallMode = false
                startVadTurn(true)
            }
        } else {
            onShowToast("需要麦克风权限才能开始口语对话")
        }
    }

    fun requestMicStart(mode: String) {
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (ok) {
            if (mode == "CALL") {
                inCallMode = true
                startVadTurn(false)
            } else {
                inCallMode = false
                startVadTurn(true)
            }
        } else {
            pendingMicAction = mode
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun requestReview() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val userTurns = turns.filter { it.role == "user" }
        if (userTurns.isEmpty() || !settings.hasTextKey()) {
            reviewCards = DemoData.demoReviewCards
            showReviewStack = true
            if (!settings.hasTextKey()) onShowToast("展示示例诊断卡；填入 Key 后可启用 Qwen-Omni 听音纠音")
            return
        }
        orbState = OrbState.THINKING
        scope.launch {
            val wav = lastUserWav
            val res = if (wav != null && wav.exists()) {
                apiClient.analyzeSpokenAudio(settings, wav, turns.toList())
            } else {
                apiClient.generateSpeakingReview(settings, turns.toList())
            }
            orbState = OrbState.IDLE
            res.fold(
                onSuccess = { cards ->
                    reviewCards = if (cards.isEmpty()) DemoData.demoReviewCards else cards
                    showReviewStack = true
                },
                onFailure = { err -> onShowToast(err.message ?: "复盘生成失败") }
            )
        }
    }

    fun toggleTranslateTurn(idx: Int, text: String) {
        if (translations.containsKey(idx)) {
            hiddenTranslations = if (idx in hiddenTranslations) hiddenTranslations - idx else hiddenTranslations + idx
            return
        }
        translatingIndices = translatingIndices + idx
        scope.launch {
            val translator = LiveTranslator(apiClient)
            val zh = try {
                if (settings.hasTextKey()) {
                    apiClient.translateSentence(settings, text).getOrElse {
                        translator.translateOffline(text).orEmpty()
                    }
                } else {
                    translator.translateOffline(text).orEmpty()
                }
            } finally {
                translator.close()
            }
            translatingIndices = translatingIndices - idx
            if (zh.isNotBlank()) {
                translations[idx] = zh.trim()
                hiddenTranslations = hiddenTranslations - idx
            } else {
                onShowToast("暂无法翻译，请检查网络或 API Key")
            }
        }
    }

    fun saveReviewCard(card: SpeakingReviewCard) {
        scope.launch {
            val expr = card.naturalDaily.trim()
            if (expr.isEmpty()) return@launch
            if (dao.countVocabByExample(expr) > 0) {
                onShowToast("这条表达已在词库中")
                return@launch
            }
            runCatching {
                dao.insertVocabCards(
                    listOf(
                        VocabCardEntity(
                            sourceType = "SPEAKING",
                            word = expr.take(44),
                            ipa = "",
                            zhMeaning = card.issueZh.ifBlank { "口语复盘地道表达" },
                            exampleEn = expr,
                            exampleZh = card.tipZh,
                            isStarred = true
                        )
                    )
                )
            }
            onShowToast("已收藏到复盘词库")
        }
    }

    fun resetConversation() {
        vadRecorder.stopEarly(deliverIfSpeech = false)
        inCallMode = false
        isSingleMicRecording = false
        tts.setOnStateChanged {}
        tts.stop()
        orbState = OrbState.IDLE
        turns.clear()
        turns.add(INITIAL_GREETING)
        translations.clear()
        hiddenTranslations = emptySet()
        translatingIndices = emptySet()
        showReviewStack = false
        reviewCards = emptyList()
        lastUserWav = null
        activePhotoContext = null
        onShowToast("已开启新话题")
    }

    val boosted = orbState == OrbState.LISTENING || orbState == OrbState.SPEAKING
    val glassSurface = if (colors.isDark) Color(0x9E181E30) else Color(0xB8FFFFFF)
    val glassBorder = if (colors.isDark) Color.White.copy(alpha = 0.12f) else Color(0xFF0F172A).copy(alpha = 0.08f)

    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    Box(modifier = Modifier.fillMaxSize()) {
        AuroraStudioBackdrop(isDark = colors.isDark, boosted = boosted, modifier = Modifier.fillMaxSize())
        Column(modifier = Modifier.fillMaxSize().padding(top = 12.dp, bottom = if (imeVisible) 4.dp else 92.dp)) {
            BuddyHeaderBar(
                memoryCount = memories.size,
                canReset = turns.size > 1,
                glassSurface = glassSurface,
                glassBorder = glassBorder,
                onResetChat = ::resetConversation,
                onOpenMemory = { showMemorySheet = true },
                onRequestReview = ::requestReview
            )
            Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                ElasticUnderlineTabs(
                    tabs = personas.map { it.title },
                    selectedIndex = selectedPersonaIdx,
                    onSelect = { idx -> scope.launch { settingsRepo.setBuddyPersona(personas[idx].id) } }
                )
            }
            BuddyOrbSection(
                orbState = orbState,
                micAmp = micAmp,
                vadPartial = vadPartial,
                boosted = boosted,
                inCallMode = inCallMode,
                isSingleMicRecording = isSingleMicRecording,
                onFinishSpeakingNow = { vadRecorder.stopEarly(deliverIfSpeech = true) }
            )
            BuddyReviewSection(
                visible = showReviewStack,
                reviewCards = reviewCards,
                onClose = { showReviewStack = false },
                onSpeak = { text ->
                    EchoPlaybackService.pauseForShadowing()
                    tts.speak(text, settings.ttsSpeed, speakerIdOverride = settings.voiceId)
                },
                onSaveCard = ::saveReviewCard
            )
            BuddyChatBubbleList(
                turns = turns,
                translations = translations,
                hiddenTranslations = hiddenTranslations,
                translatingIndices = translatingIndices,
                listState = listState,
                glassSurface = glassSurface,
                glassBorder = glassBorder,
                onSpeakTurn = ::speakReply,
                onToggleTranslate = ::toggleTranslateTurn,
                modifier = Modifier.weight(1f)
            )
            BuddyComposerDock(
                inCallMode = inCallMode,
                isSingleMicRecording = isSingleMicRecording,
                inputText = inputText,
                glassSurface = glassSurface,
                glassBorder = glassBorder,
                onInputChange = { inputText = it },
                onToggleCall = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (inCallMode) {
                        inCallMode = false
                        isSingleMicRecording = false
                        vadRecorder.stopEarly(deliverIfSpeech = false)
                        tts.setOnStateChanged {}
                        tts.stop()
                        orbState = OrbState.IDLE
                    } else {
                        if (isSingleMicRecording) vadRecorder.stopEarly(deliverIfSpeech = false)
                        requestMicStart("CALL")
                    }
                },
                onToggleSingleMic = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (isSingleMicRecording) {
                        vadRecorder.stopEarly(deliverIfSpeech = true)
                    } else {
                        if (inCallMode) {
                            inCallMode = false
                            vadRecorder.stopEarly(deliverIfSpeech = false)
                        }
                        requestMicStart("SINGLE")
                    }
                },
                onSendText = { sendMessage(inputText) }
            )
        }

        if (showMemorySheet) {
            BuddyMemorySheet(
                memories = memories,
                newMemoryText = newMemoryText,
                onNewMemoryTextChange = { newMemoryText = it },
                onAddMemory = {
                    val fact = newMemoryText.trim()
                    if (fact.isNotEmpty()) {
                        newMemoryText = ""
                        scope.launch { dao.insertMemory(BuddyMemoryEntity(factText = fact)) }
                    }
                },
                onDeleteMemory = { mem -> scope.launch { dao.deleteMemory(mem) } },
                onLongClickMemory = { memoryToDelete = it },
                onDismiss = { showMemorySheet = false }
            )
        }

        memoryToDelete?.let { mem ->
            BuddyDeleteMemoryDialog(
                memory = mem,
                onConfirm = {
                    memoryToDelete = null
                    scope.launch {
                        dao.deleteMemory(mem)
                        onShowToast("已删除记忆")
                    }
                },
                onDismiss = { memoryToDelete = null }
            )
        }
    }
}
