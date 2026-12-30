package com.echoflow.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.echoflow.app.data.audio.SimpleVadRecorder
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.local.BuddyMemoryEntity
import com.echoflow.app.data.local.DailyActivityEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.remote.ChatTurn
import com.echoflow.app.data.remote.DemoData
import com.echoflow.app.data.remote.SpeakingReviewCard
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.BuddyPersona
import com.echoflow.app.data.settings.SettingsRepository
import com.echoflow.app.ui.components.AuroraStudioBackdrop
import com.echoflow.app.ui.components.ElasticUnderlineTabs
import com.echoflow.app.ui.components.HarmonicSpectrumRibbon
import com.echoflow.app.ui.components.OrbState
import com.echoflow.app.ui.components.SwipeableDiagnosisStack
import com.echoflow.app.ui.components.VoiceOrb
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
            onDispose { vadRecorder.stopEarly() }
        }

        var orbState by remember { mutableStateOf(OrbState.IDLE) }
        var inCallMode by remember { mutableStateOf(false) }
        var lastUserWav by remember { mutableStateOf<File?>(null) }
        var inputText by remember { mutableStateOf("") }
        var showMemorySheet by remember { mutableStateOf(false) }
        var memoryToDelete by remember { mutableStateOf<BuddyMemoryEntity?>(null) }
        var newMemoryText by remember { mutableStateOf("") }
        var activePhotoContext by remember(photoContext) { mutableStateOf(photoContext) }
        var reviewCards by remember { mutableStateOf<List<SpeakingReviewCard>>(emptyList()) }
        var showReviewStack by remember { mutableStateOf(false) }

        val turns = remember {
            mutableStateListOf(
                ChatTurn(
                    role = "assistant",
                    content = "Hey! Take your time — if a word slips your mind, just drop it in Chinese and I'll catch it. What's been on your mind today?"
                )
            )
        }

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

        lateinit var startNextVadTurn: () -> Unit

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
                    orbState = OrbState.SPEAKING
                    tts.setOnStateChanged {
                        orbState = OrbState.IDLE
                        if (inCallMode) startNextVadTurn()
                    }
                    tts.speak("Nice start! Tell me a bit more about your day.", settings.ttsSpeed, speakerIdOverride = settings.voiceId)
                    return@launch
                }

                val res = apiClient.chatWithBuddy(settings, turns.dropLast(1), clean, memories, currentPersona, activePhotoContext)
                res.fold(
                    onSuccess = { reply ->
                        turns.add(ChatTurn("assistant", reply))
                        orbState = OrbState.SPEAKING
                        tts.setOnStateChanged {
                            orbState = OrbState.IDLE
                            if (inCallMode) startNextVadTurn()
                        }
                        tts.speak(reply, settings.ttsSpeed, speakerIdOverride = settings.voiceId)
                    },
                    onFailure = { err ->
                        orbState = OrbState.IDLE
                        inCallMode = false
                        onShowToast(err.message ?: "老友暂时没连上")
                    }
                )
            }
        }

        startNextVadTurn = {
            if (inCallMode) {
                orbState = OrbState.LISTENING
                vadRecorder.startTurn(
                    onComplete = { res ->
                        if (res.transcript.isNotBlank()) {
                            sendMessage(res.transcript, res.wavFile)
                        } else {
                            lastUserWav = res.wavFile
                            sendMessage("(spoken audio turn)", res.wavFile)
                        }
                    },
                    onError = { msg ->
                        orbState = OrbState.IDLE
                        inCallMode = false
                        onShowToast(msg)
                    }
                )
            }
        }

        val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                inCallMode = true
                startNextVadTurn()
            } else onShowToast("需要麦克风权限才能开启语音电话")
        }

        val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            orbState = OrbState.IDLE
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                if (!spoken.isNullOrBlank()) sendMessage(spoken)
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

        val boosted = orbState == OrbState.LISTENING || orbState == OrbState.SPEAKING
        val glassSurface = if (colors.isDark) Color(0x9E181E30) else Color(0xB8FFFFFF)
        val glassBorder = if (colors.isDark) Color.White.copy(alpha = 0.12f) else Color(0xFF0F172A).copy(alpha = 0.08f)

        Box(modifier = Modifier.fillMaxSize()) {
            AuroraStudioBackdrop(
                isDark = colors.isDark,
                boosted = boosted,
                modifier = Modifier.fillMaxSize()
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 12.dp, bottom = 92.dp)
            ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("口语老友", color = colors.ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(glassSurface)
                            .border(0.6.dp, glassBorder, CircleShape)
                            .clickable { showMemorySheet = true }
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Psychology, contentDescription = null, tint = colors.cobalt, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("记忆 ${memories.size}", color = colors.ink, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.cobalt.copy(alpha = if (colors.isDark) 0.20f else 0.12f))
                            .border(0.6.dp, colors.cobalt.copy(alpha = 0.26f), CircleShape)
                            .clickable { requestReview() }
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = colors.cobalt, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("听音复盘", color = colors.cobalt, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                ElasticUnderlineTabs(
                    tabs = personas.map { it.title },
                    selectedIndex = selectedPersonaIdx,
                    onSelect = { idx -> scope.launch { settingsRepo.setBuddyPersona(personas[idx].id) } }
                )
            }

            // Center Living Pearl-Cobalt VoiceOrb + 17-Bar Harmonic Spectrum Ribbon
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                VoiceOrb(
                    state = orbState,
                    accentColor = colors.cobalt,
                    amplitude = micAmp,
                    isDark = colors.isDark,
                    modifier = Modifier.size(144.dp)
                )
                HarmonicSpectrumRibbon(
                    state = orbState,
                    accentColor = colors.cobalt,
                    amplitude = micAmp,
                    isDark = colors.isDark,
                    modifier = Modifier.width(188.dp).height(26.dp)
                )
                val orbHint = when {
                    orbState == OrbState.LISTENING && vadPartial.isNotBlank() -> vadPartial.takeLast(36)
                    orbState == OrbState.LISTENING -> "正在听..."
                    orbState == OrbState.THINKING -> "思考中..."
                    orbState == OrbState.SPEAKING -> "说话中"
                    else -> ""
                }
                if (orbHint.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = orbHint,
                        color = if (boosted) colors.cobalt else colors.muted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
            }

            AnimatedVisibility(visible = showReviewStack && reviewCards.isNotEmpty()) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("左右划动翻阅诊断卡", color = colors.muted, fontSize = 12.sp)
                        IconButton(onClick = { showReviewStack = false }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.muted, modifier = Modifier.size(18.dp))
                        }
                    }
                    SwipeableDiagnosisStack(items = reviewCards, onEmptyReset = {}) { card, idx, total ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(colors.surface)
                                .border(0.5.dp, colors.hairline, RoundedCornerShape(22.dp))
                                .padding(18.dp)
                        ) {
                            Text("CARD ${idx + 1} / $total", color = colors.cobalt, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("原句：${card.original}", color = colors.muted, fontSize = 12.5.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(card.issueZh, color = colors.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceSubtle)
                                    .clickable { tts.speak(card.naturalDaily, settings.ttsSpeed, speakerIdOverride = settings.voiceId) }
                                    .padding(12.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("母语地道说法", color = colors.subtleInk, fontSize = 11.sp)
                                    Text(card.naturalDaily, color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "朗读", tint = colors.cobalt, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(card.tipZh, color = colors.muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(turns) { turn ->
                    val isUser = turn.role == "user"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(if (isUser) 0.78f else 0.90f)
                                .clip(RoundedCornerShape(if (isUser) 20.dp else 12.dp))
                                .background(if (isUser) glassSurface else Color.Transparent)
                                .then(
                                    if (isUser) Modifier.border(0.6.dp, glassBorder, RoundedCornerShape(20.dp))
                                    else Modifier
                                )
                                .clickable(enabled = !isUser) {
                                    tts.speak(turn.content, settings.ttsSpeed, speakerIdOverride = settings.voiceId)
                                }
                                .padding(horizontal = if (isUser) 15.dp else 2.dp, vertical = if (isUser) 10.dp else 4.dp)
                        ) {
                            Text(
                                text = turn.content,
                                color = if (isUser) colors.ink else colors.ink.copy(alpha = 0.92f),
                                fontSize = if (isUser) 14.5.sp else 16.sp,
                                lineHeight = if (isUser) 21.sp else 24.sp
                            )
                        }
                    }
                }
            }

            // Composer dock: Hands-free VAD Call + Quick Mic + Text input
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (inCallMode) colors.danger else colors.cobalt)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            if (inCallMode) {
                                inCallMode = false
                                vadRecorder.stopEarly()
                                tts.stop()
                                orbState = OrbState.IDLE
                            } else {
                                val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (ok) {
                                    inCallMode = true
                                    startNextVadTurn()
                                } else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (inCallMode) Icons.Rounded.CallEnd else Icons.Rounded.Call,
                        contentDescription = "免手语音电话",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(glassSurface)
                        .border(0.6.dp, glassBorder, CircleShape)
                        .clickable {
                            try {
                                orbState = OrbState.LISTENING
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "说英文或夹中文都可以")
                                }
                                voiceLauncher.launch(intent)
                            } catch (_: Exception) {
                                orbState = OrbState.IDLE
                                onShowToast("请直接点蓝色电话键使用内置离线识别")
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = "单次语音", tint = colors.ink, modifier = Modifier.size(20.dp))
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(CircleShape)
                        .background(glassSurface)
                        .border(0.6.dp, glassBorder, CircleShape)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (inputText.isEmpty()) Text("输入或夹中文...", color = colors.subtleInk, fontSize = 13.5.sp)
                        BasicTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            singleLine = true,
                            textStyle = TextStyle(color = colors.ink, fontSize = 14.sp),
                            cursorBrush = SolidColor(colors.cobalt),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    IconButton(onClick = { sendMessage(inputText) }, enabled = inputText.isNotBlank(), modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "发送",
                            tint = if (inputText.isNotBlank()) colors.cobalt else colors.subtleInk,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        if (showMemorySheet) {
            ModalBottomSheet(
                onDismissRequest = { showMemorySheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = colors.surface,
                contentColor = colors.ink
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                    Text("老友的轻量记忆", color = colors.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceSubtle)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (newMemoryText.isEmpty()) Text("如：喜欢打乒乓球 / 最近忙答辩", color = colors.subtleInk, fontSize = 13.sp)
                            BasicTextField(
                                value = newMemoryText,
                                onValueChange = { newMemoryText = it },
                                singleLine = true,
                                textStyle = TextStyle(color = colors.ink, fontSize = 13.5.sp),
                                cursorBrush = SolidColor(colors.cobalt),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.ink)
                                .clickable {
                                    val fact = newMemoryText.trim()
                                    if (fact.isNotEmpty()) {
                                        newMemoryText = ""
                                        scope.launch { dao.insertMemory(BuddyMemoryEntity(factText = fact)) }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "添加", tint = colors.canvas)
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    memories.forEach { mem ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceSubtle)
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        memoryToDelete = mem
                                    }
                                )
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(mem.factText, color = colors.ink, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                            IconButton(onClick = { scope.launch { dao.deleteMemory(mem) } }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", tint = colors.muted, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
        memoryToDelete?.let { mem ->
            AlertDialog(
                onDismissRequest = { memoryToDelete = null },
                containerColor = colors.surface,
                titleContentColor = colors.ink,
                textContentColor = colors.muted,
                title = { Text("删除这条记忆？", fontWeight = FontWeight.SemiBold) },
                text = { Text(mem.factText) },
                confirmButton = {
                    TextButton(onClick = {
                        memoryToDelete = null
                        scope.launch {
                            dao.deleteMemory(mem)
                            onShowToast("已删除记忆")
                        }
                    }) {
                        Text("删除", color = colors.danger, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { memoryToDelete = null }) {
                        Text("取消", color = colors.muted)
                    }
                }
            )
        }
        } // close Aurora Box
}
