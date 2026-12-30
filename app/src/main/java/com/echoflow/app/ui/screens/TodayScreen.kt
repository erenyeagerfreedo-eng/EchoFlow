package com.echoflow.app.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.echoflow.app.data.audio.ChineseVoiceSpeaker
import com.echoflow.app.data.audio.HonestPlaybackTracker
import com.echoflow.app.data.audio.KokoroVoice
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.fsrs.FsrsRating
import com.echoflow.app.data.fsrs.FsrsScheduler
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.DailyActivityEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.local.LifetimeStats
import com.echoflow.app.data.local.PhotoSnapEntity
import com.echoflow.app.data.local.VocabCardEntity
import com.echoflow.app.data.podcast.AiPodcastGenerator
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.HomeStyle
import com.echoflow.app.service.EchoPlaybackBus
import com.echoflow.app.ui.components.InsetGroupedSection
import com.echoflow.app.ui.components.SwipeableDiagnosisStack
import com.echoflow.app.ui.components.zAxisPushback
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TodayScreen(
    settings: AppSettings,
    activities: List<DailyActivityEntity>,
    lifetimeStats: LifetimeStats = LifetimeStats(),
    audioEntries: List<AudioEntryEntity>,
    recentVocab: List<VocabCardEntity>,
    dueVocab: List<VocabCardEntity>,
    latestSnap: PhotoSnapEntity? = null,
    isLiveCaptionRunning: Boolean,
    dao: EchoDao,
    apiClient: AiApiClient,
    tts: TtsSpeaker,
    autoPlayTrigger: Boolean,
    onAutoPlayConsumed: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLiveCaption: () -> Unit,
    onOpenPhoto: () -> Unit,
    onOpenPhotoDetail: (Long) -> Unit = {},
    onOpenListen: () -> Unit,
    onOpenAudioDetail: (AudioEntryEntity) -> Unit,
    onToggleThemeWithReveal: (Offset) -> Unit = {},
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = EchoTheme.colors
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val homeStyle = HomeStyle.fromId(settings.homeStyle)

    val isSpeaking by tts.isSpeaking.collectAsState()
    val isPreparing by tts.isPreparing.collectAsState()
    val playingId by tts.currentPlayingId.collectAsState()
    val playback by EchoPlaybackBus.state.collectAsState()
    val chineseSpeaker = remember { ChineseVoiceSpeaker(context, settings.externalTtsPackage) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { chineseSpeaker.shutdown() }
    }
    val hasResumeTrack = playback.audioSource.isNotBlank()
    val isHeroPlaying = if (hasResumeTrack) playback.isPlaying else (isSpeaking && playingId == "today_hero")

    var generatingPodcast by remember { mutableStateOf(false) }
    var genStatus by remember { mutableStateOf("") }
    var showReviewSheet by remember { mutableStateOf(false) }
    var showStatsSheet by remember { mutableStateOf(false) }
    var showAllVocabSheet by remember { mutableStateOf(false) }
    var vocabToDelete by remember { mutableStateOf<VocabCardEntity?>(null) }

    val hour = remember { LocalTime.now().hour }
    val greeting = remember(hour) {
        when {
            hour in 5..11 -> "Good morning"
            hour in 12..17 -> "Good afternoon"
            hour in 18..22 -> "Good evening"
            else -> "Late night FM"
        }
    }
    val shortDateLabel = remember {
        LocalDate.now().format(DateTimeFormatter.ofPattern("EEE · MMM d", Locale.US)).uppercase(Locale.US)
    }

    val todayKey = remember { LocalDate.now().toString() }
    val todayAct = activities.firstOrNull { it.dateKey == todayKey }
    val listenedSec = todayAct?.listenSeconds ?: 0
    val goalMin = settings.dailyGoalMinutes.coerceAtLeast(1)
    val goalProgress = (listenedSec.toFloat() / (goalMin * 60f)).coerceIn(0f, 1f)

    val heatmapLevels = remember(activities) {
        val map = activities.associateBy { it.dateKey }
        (55 downTo 0).map { daysAgo ->
            val key = LocalDate.now().minusDays(daysAgo.toLong()).toString()
            val act = map[key]
            val score = (act?.listenSeconds ?: 0) / 180 + (act?.spokenSentences ?: 0) / 3 + (act?.photoCount ?: 0)
            score.coerceIn(0, 3)
        }
    }

    val featuredPodcast = audioEntries.firstOrNull { it.sourceType == "AI_PODCAST" } ?: audioEntries.firstOrNull()
    val hostA = KokoroVoice.fromSid(settings.podcastHostAId)
    val hostB = KokoroVoice.fromSid(settings.podcastHostBId)

    val heroBadge = if (hasResumeTrack) "继续收听 · 锁屏耳机" else "ECHO FM · ${hostA.displayName.uppercase()} & ${hostB.displayName.uppercase()}"
    val heroTitle = if (hasResumeTrack) playback.title.ifBlank { "正在收听" } else (featuredPodcast?.title ?: "Daily Echo FM")
    val heroSubtitle = when {
        generatingPodcast -> genStatus
        isPreparing && isHeroPlaying -> "加载音色中..."
        hasResumeTrack && playback.isPlaying -> "正在播放 · 轻触打开全文"
        hasResumeTrack -> "已暂停 · 轻触继续收听"
        isHeroPlaying -> "正在柔声播送..."
        else -> "轻点右侧直接开听"
    }

    fun togglePodcastPlayback() {
        if (hasResumeTrack) {
            onOpenAudioDetail(
                AudioEntryEntity(
                    id = playback.entryId,
                    title = playback.title,
                    subtitle = playback.subtitle,
                    sourceType = "RSS",
                    audioPathOrUrl = playback.audioSource,
                    coverColorInt = 0xFF1F2937.toInt(),
                    durationMs = playback.durationMs.toLong(),
                    transcriptJson = playback.transcriptJson
                )
            )
            return
        }
        val entry = featuredPodcast ?: return
        if (entry.audioPathOrUrl.startsWith("/") && File(entry.audioPathOrUrl).exists()) {
            onOpenAudioDetail(entry)
            return
        }
        if (isHeroPlaying) {
            tts.stop()
            return
        }
        val pairs = parseTranscriptPairs(entry.transcriptJson)
        if (pairs.isEmpty()) {
            onShowToast("当前节目还没有可播放文稿")
            return
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (settings.bilingualCompanion && pairs.any { it.second.isNotBlank() }) {
            tts.speakBilingualQueue(
                pairs = pairs,
                rateOverride = settings.ttsSpeed,
                playingId = "today_hero",
                speakerIdOverride = settings.voiceId,
                onSpeakChinese = { zh -> chineseSpeaker.speakChineseUnified(zh, settings, tts) },
                onRealSecondPlayed = { deltaSec ->
                    scope.launch {
                        val prev = dao.getActivityForDate(todayKey) ?: DailyActivityEntity(todayKey)
                        dao.upsertActivity(prev.copy(listenSeconds = prev.listenSeconds + deltaSec))
                    }
                }
            )
        } else {
            tts.speakQueue(
                lines = pairs.map { it.first },
                rateOverride = settings.ttsSpeed,
                playingId = "today_hero",
                speakerIdOverride = settings.voiceId,
                onRealSecondPlayed = { deltaSec ->
                    scope.launch {
                        val prev = dao.getActivityForDate(todayKey) ?: DailyActivityEntity(todayKey)
                        dao.upsertActivity(prev.copy(listenSeconds = prev.listenSeconds + deltaSec))
                    }
                }
            )
        }
    }

    fun generateDualHostPodcast() {
        if (generatingPodcast) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        generatingPodcast = true
        genStatus = "准备中..."
        scope.launch {
            val res = AiPodcastGenerator.generateDailyEpisode(
                context = context,
                settings = settings,
                dao = dao,
                apiClient = apiClient,
                tts = tts,
                onProgress = { msg -> genStatus = msg }
            )
            generatingPodcast = false
            genStatus = ""
            res.fold(
                onSuccess = { newEntry ->
                    onShowToast("今日双人播客已合成（${hostA.displayName} & ${hostB.displayName}）")
                    onOpenAudioDetail(newEntry)
                },
                onFailure = { err ->
                    onShowToast(err.message ?: "播客合成失败")
                }
            )
        }
    }

    fun speakVocab(card: VocabCardEntity, playKey: String) {
        val rowPlaying = isSpeaking && playingId == playKey
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (rowPlaying) tts.stop()
        else tts.speak(
            text = "${card.word}. ${card.exampleEn}",
            rateOverride = settings.ttsSpeed,
            playingId = playKey,
            speakerIdOverride = settings.voiceId
        )
    }

    fun openReview() {
        if (dueVocab.isEmpty()) onShowToast("今天没有到期的复习卡片")
        else showReviewSheet = true
    }

    LaunchedEffect(autoPlayTrigger, featuredPodcast) {
        if (autoPlayTrigger && featuredPodcast != null && !isHeroPlaying) {
            onAutoPlayConsumed()
            togglePodcastPlayback()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zAxisPushback(active = showReviewSheet || showStatsSheet)
    ) {
        Crossfade(
            targetState = homeStyle,
            animationSpec = tween(260),
            label = "home_style_switch"
        ) { style ->
            when (style) {
                HomeStyle.AURORA -> TodayAuroraContent(
                    isDark = colors.isDark,
                    greeting = greeting,
                    dateLabel = shortDateLabel,
                    heroBadge = heroBadge,
                    heroTitle = heroTitle,
                    heroSubtitle = heroSubtitle,
                    isHeroPlaying = isHeroPlaying,
                    generatingPodcast = generatingPodcast,
                    listenedSec = listenedSec,
                    goalMin = goalMin,
                    goalProgress = goalProgress,
                    lifetimeStats = lifetimeStats,
                    dueCount = dueVocab.size,
                    latestSnap = latestSnap,
                    recentVocab = recentVocab,
                    isSpeaking = isSpeaking,
                    playingId = playingId,
                    isLiveCaptionRunning = isLiveCaptionRunning,
                    onTogglePlay = { togglePodcastPlayback() },
                    onGeneratePodcast = { generateDualHostPodcast() },
                    onOpenReview = { openReview() },
                    onOpenStats = { showStatsSheet = true },
                    onOpenPhoto = onOpenPhoto,
                    onOpenListen = onOpenListen,
                    onOpenLiveCaption = onOpenLiveCaption,
                    onOpenSettings = onOpenSettings,
                    onToggleThemeWithReveal = { origin ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleThemeWithReveal(origin)
                    },
                    onShowAllVocab = { showAllVocabSheet = true },
                    onSpeakVocab = { card -> speakVocab(card, "vocab_${card.id}") },
                    onLongPressVocab = { card ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vocabToDelete = card
                    }
                )

                HomeStyle.EDITORIAL -> TodayEditorialContent(
                    isDark = colors.isDark,
                    greeting = greeting,
                    dateLabel = shortDateLabel,
                    heroBadge = if (hasResumeTrack) "CONTINUE · RESUME" else "ECHO FM · DAILY ISSUE",
                    heroHostLine = if (hasResumeTrack) heroSubtitle else "${hostA.displayName} & ${hostB.displayName} · 每日精听",
                    heroTitle = heroTitle,
                    isHeroPlaying = isHeroPlaying,
                    generatingPodcast = generatingPodcast,
                    genStatus = genStatus,
                    listenedSec = listenedSec,
                    goalMin = goalMin,
                    lifetimeStats = lifetimeStats,
                    dueCount = dueVocab.size,
                    latestSnap = latestSnap,
                    recentVocab = recentVocab,
                    isSpeaking = isSpeaking,
                    playingId = playingId,
                    isLiveCaptionRunning = isLiveCaptionRunning,
                    onTogglePlay = { togglePodcastPlayback() },
                    onGeneratePodcast = { generateDualHostPodcast() },
                    onOpenReview = { openReview() },
                    onOpenStats = { showStatsSheet = true },
                    onOpenPhoto = onOpenPhoto,
                    onOpenListen = onOpenListen,
                    onOpenLiveCaption = onOpenLiveCaption,
                    onOpenSettings = onOpenSettings,
                    onToggleThemeWithReveal = { origin ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleThemeWithReveal(origin)
                    },
                    onShowAllVocab = { showAllVocabSheet = true },
                    onSpeakVocab = { card -> speakVocab(card, "vocab_${card.id}") },
                    onLongPressVocab = { card ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vocabToDelete = card
                    }
                )
            }
        }
    }

    // 联动弹窗底色（方案 B 下使用暖宣纸 / 哑光炭黑，表里如一）
    val isEditorial = homeStyle == HomeStyle.EDITORIAL
    val sheetBg = when {
        isEditorial && colors.isDark -> Color(0xFF1A1B1E)
        isEditorial -> Color(0xFFFAF8F4)
        else -> colors.surface
    }
    val sheetCardBg = when {
        isEditorial && colors.isDark -> Color(0xFF111214)
        isEditorial -> Color(0xFFF1EDE4)
        else -> colors.canvas
    }
    val sheetAccent = when {
        isEditorial && colors.isDark -> Color(0xFF8EA8D6)
        isEditorial -> Color(0xFF1F4B99)
        else -> colors.cobalt
    }

    // 累计统计弹窗（全历史总听懂时长 + 8 周热力图）
    if (showStatsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showStatsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = sheetBg,
            contentColor = colors.ink
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("累计统计", color = colors.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(sheetCardBg)
                        .border(0.5.dp, colors.hairline, RoundedCornerShape(20.dp))
                        .padding(18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("累计听懂总时长", color = colors.muted, fontSize = 12.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = HonestPlaybackTracker.formatTotalListenDetail(lifetimeStats.totalListenSeconds),
                            color = colors.ink,
                            fontFamily = if (isEditorial) FontFamily.Serif else FontFamily.SansSerif,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.5).sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(sheetAccent.copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "坚持 ${lifetimeStats.activeDays} 天",
                            color = sheetAccent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                InsetGroupedSection {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        CompactStat("今日已听", HonestPlaybackTracker.formatTotalListenShort(listenedSec))
                        CompactStat("累计开口", "${lifetimeStats.totalSpokenSentences}")
                        CompactStat("累计识物", "${lifetimeStats.totalPhotos}")
                        CompactStat("已掌握", "${lifetimeStats.totalMastered}")
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("近 8 周热力图", color = colors.muted, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(sheetCardBg)
                            .border(0.5.dp, colors.hairline, RoundedCornerShape(18.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        for (row in 0 until 7) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                for (col in 0 until 8) {
                                    val level = heatmapLevels.getOrElse(col * 7 + row) { 0 }
                                    val cellColor = when (level) {
                                        0 -> colors.surfaceSubtle
                                        1 -> sheetAccent.copy(alpha = 0.28f)
                                        2 -> sheetAccent.copy(alpha = 0.58f)
                                        else -> sheetAccent
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(14.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(cellColor)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 全部表达弹窗（支持长按删除任意一条历史保存的句子或表达）
    if (showAllVocabSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAllVocabSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = sheetBg,
            contentColor = colors.ink
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("全部表达（${recentVocab.size}）", color = colors.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(recentVocab, key = { _, item -> item.id }) { _, card ->
                        val rowPlaying = isSpeaking && playingId == "vocab_all_${card.id}"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(sheetCardBg)
                                .border(0.5.dp, colors.hairline, RoundedCornerShape(14.dp))
                                .combinedClickable(
                                    onClick = { speakVocab(card, "vocab_all_${card.id}") },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        vocabToDelete = card
                                    }
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(card.word, color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(card.zhMeaning, color = colors.muted, fontSize = 12.sp, maxLines = 1)
                            }
                            Icon(
                                imageVector = if (rowPlaying) Icons.Rounded.Pause else Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "朗读",
                                tint = if (rowPlaying) sheetAccent else colors.subtleInk,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // 长按删除表达确认弹窗
    vocabToDelete?.let { card ->
        AlertDialog(
            onDismissRequest = { vocabToDelete = null },
            containerColor = sheetBg,
            titleContentColor = colors.ink,
            textContentColor = colors.muted,
            title = { Text("删除这条表达？", fontWeight = FontWeight.SemiBold) },
            text = { Text("将移除「${card.word}」") },
            confirmButton = {
                TextButton(onClick = {
                    vocabToDelete = null
                    scope.launch {
                        dao.deleteVocabCard(card)
                        onShowToast("已删除 ${card.word}")
                    }
                }) {
                    Text("删除", color = colors.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { vocabToDelete = null }) {
                    Text("取消", color = colors.muted)
                }
            }
        )
    }

    // FSRS Swipeable 3-Min Personal Review Sheet
    if (showReviewSheet && dueVocab.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = { showReviewSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = sheetBg,
            contentColor = colors.ink
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp)
            ) {
                Text("FSRS 个人复盘（到期 ${dueVocab.size} 条）", color = colors.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(16.dp))

                SwipeableDiagnosisStack(
                    items = dueVocab,
                    onEmptyReset = { showReviewSheet = false }
                ) { card, idx, total ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(sheetCardBg)
                            .border(0.5.dp, colors.hairline, RoundedCornerShape(22.dp))
                            .padding(20.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${card.sourceType} · ${idx + 1}/$total",
                                color = sheetAccent,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp
                            )
                            IconButton(
                                onClick = {
                                    tts.speak("${card.word}. ${card.exampleEn}", settings.ttsSpeed, speakerIdOverride = settings.voiceId)
                                },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "朗读", tint = colors.ink, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(card.word, color = colors.ink, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                        if (card.ipa.isNotBlank()) {
                            Text(card.ipa, color = colors.subtleInk, fontFamily = FontFamily.Monospace, fontSize = 12.5.sp)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(card.zhMeaning, color = colors.muted, fontSize = 14.sp)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(card.exampleEn, color = colors.ink, fontSize = 14.5.sp, lineHeight = 21.sp)
                        Spacer(modifier = Modifier.height(18.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FsrsRating.entries.forEach { rating ->
                                val isPrimary = rating == FsrsRating.GOOD
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(CircleShape)
                                        .background(if (isPrimary) colors.ink else sheetBg)
                                        .border(0.5.dp, colors.hairline, CircleShape)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            val next = FsrsScheduler.scheduleNext(card.fsrsStability, card.fsrsDifficulty, rating)
                                            scope.launch {
                                                dao.updateVocabCard(
                                                    card.copy(
                                                        fsrsStability = next.stability,
                                                        fsrsDifficulty = next.difficulty,
                                                        nextReviewAt = next.nextReviewAtMs
                                                    )
                                                )
                                                val today = dao.getActivityForDate(todayKey) ?: DailyActivityEntity(todayKey)
                                                if (rating == FsrsRating.GOOD || rating == FsrsRating.EASY) {
                                                    dao.upsertActivity(today.copy(masteredCount = today.masteredCount + 1))
                                                }
                                            }
                                            onShowToast("${rating.label} · 下次复习：${if (next.intervalDays == 0) "10 分钟后" else "${next.intervalDays} 天后"}")
                                        }
                                        .padding(vertical = 9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = rating.label,
                                        color = if (isPrimary) colors.canvas else colors.ink,
                                        fontSize = 12.sp,
                                        fontWeight = if (isPrimary) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// 方案 A：沉浸光晕融合流（Apple Music / Endel / VisionOS）— 默认风格
// =============================================================================
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TodayAuroraContent(
    isDark: Boolean,
    greeting: String,
    dateLabel: String,
    heroBadge: String,
    heroTitle: String,
    heroSubtitle: String,
    isHeroPlaying: Boolean,
    generatingPodcast: Boolean,
    listenedSec: Int,
    goalMin: Int,
    goalProgress: Float,
    lifetimeStats: LifetimeStats,
    dueCount: Int,
    latestSnap: PhotoSnapEntity?,
    recentVocab: List<VocabCardEntity>,
    isSpeaking: Boolean,
    playingId: String?,
    isLiveCaptionRunning: Boolean,
    onTogglePlay: () -> Unit,
    onGeneratePodcast: () -> Unit,
    onOpenReview: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenPhoto: () -> Unit,
    onOpenListen: () -> Unit,
    onOpenLiveCaption: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleThemeWithReveal: (Offset) -> Unit,
    onShowAllVocab: () -> Unit,
    onSpeakVocab: (VocabCardEntity) -> Unit,
    onLongPressVocab: (VocabCardEntity) -> Unit
) {
    val bg = if (isDark) Color(0xFF0A0D14) else Color(0xFFF5F6FA)
    val ink = if (isDark) Color(0xFFF3F6FB) else Color(0xFF111622)
    val muted = if (isDark) Color(0xFF9AA6BE) else Color(0xFF5D667A)
    val subtle = if (isDark) Color(0xFF68748E) else Color(0xFF8B94A7)
    val glass = if (isDark) Color.White.copy(alpha = 0.075f) else Color.White.copy(alpha = 0.76f)
    val glassStrong = if (isDark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.90f)
    val glassRim = if (isDark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.92f)
    val hairline = if (isDark) Color.White.copy(alpha = 0.08f) else Color(0xFF111622).copy(alpha = 0.07f)
    val accent = if (isDark) Color(0xFF7EB3FF) else Color(0xFF2B5CE6)
    val accentSoft = if (isDark) Color(0xFF7EB3FF).copy(alpha = 0.18f) else Color(0xFF2B5CE6).copy(alpha = 0.11f)
    val playBg = if (isDark) Color(0xFFF3F6FB) else Color(0xFF111622)
    val playInk = if (isDark) Color(0xFF0A0D14) else Color.White
    var themeBtnCenter by remember { mutableStateOf(Offset.Zero) }
    val latestPhotoVocab = remember(recentVocab) { recentVocab.firstOrNull { it.sourceType == "PHOTO" } }

    val listState = rememberLazyListState()
    val scrollOffsetPx by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 320f
            else listState.firstVisibleItemScrollOffset.toFloat()
        }
    }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(modifier = Modifier.fillMaxSize().background(bg)) {
        // 无缝穿透状态栏的顶部晨雾/极光弥散光晕（无任何硬矩形边界）
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(statusTop + 340.dp)
                .graphicsLayer { translationY = -scrollOffsetPx * 0.22f }
        ) {
            if (size.minDimension <= 1f) return@Canvas
            val w = size.width
            val h = size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (isDark) Color(0x523872E8) else Color(0x6693BEFF),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.16f, h * 0.10f),
                    radius = w * 0.72f
                ),
                radius = w * 0.72f,
                center = Offset(w * 0.16f, h * 0.10f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (isDark) Color(0x3074C6D4) else Color(0x52FED7B4),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.90f, h * 0.18f),
                    radius = w * 0.64f
                ),
                radius = w * 0.64f,
                center = Offset(w * 0.90f, h * 0.18f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (isDark) Color(0x28A78BFA) else Color(0x47C4D4FF),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.52f, h * 0.44f),
                    radius = w * 0.58f
                ),
                radius = w * 0.58f,
                center = Offset(w * 0.52f, h * 0.44f)
            )
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, bg),
                    startY = h * 0.48f,
                    endY = h
                )
            )
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                top = statusTop + 14.dp,
                bottom = 118.dp,
                start = 22.dp,
                end = 22.dp
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            // 极简顶栏：左日期，右微徽章「复盘 N」+ 字幕 + 设置
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = dateLabel,
                        color = muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 1.4.sp
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .background(glassStrong)
                                .border(0.5.dp, glassRim, CircleShape)
                                .clickable(onClick = onOpenReview)
                                .padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text("复盘", color = ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "$dueCount",
                                color = if (dueCount > 0) accent else subtle,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (isLiveCaptionRunning) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(accentSoft)
                                    .border(0.5.dp, accent.copy(alpha = 0.35f), CircleShape)
                                    .clickable(onClick = onOpenLiveCaption),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Subtitles,
                                    contentDescription = "返回实时字幕",
                                    tint = accent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(glass)
                                .border(0.5.dp, glassRim, CircleShape)
                                .onGloballyPositioned { coords ->
                                    val pos = coords.positionInRoot()
                                    themeBtnCenter = Offset(pos.x + coords.size.width / 2f, pos.y + coords.size.height / 2f)
                                }
                                .clickable { onToggleThemeWithReveal(themeBtnCenter) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = if (isDark) "切换浅色主题" else "切换深色主题",
                                tint = ink,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(glass)
                                .border(0.5.dp, glassRim, CircleShape)
                                .clickable(onClick = onOpenSettings),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "设置",
                                tint = ink,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // 大问候
            item {
                Text(
                    text = greeting,
                    color = ink,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.8).sp,
                    modifier = Modifier.padding(top = 14.dp)
                )
            }

            // 无框 Echo FM 氛围主角区（直接浮于顶部柔光里，零硬边框）
            item {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 24.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AnimatedEqBars(color = accent, running = isHeroPlaying)
                        Text(
                            text = heroBadge,
                            color = muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 1.1.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable(onClick = onTogglePlay)
                                .padding(end = 14.dp)
                        ) {
                            Text(
                                text = heroTitle,
                                color = ink,
                                fontSize = 23.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.4).sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(5.dp))
                            Text(
                                text = heroSubtitle,
                                color = muted,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .shadow(
                                    elevation = if (isHeroPlaying) 18.dp else 14.dp,
                                    shape = CircleShape,
                                    ambientColor = if (isHeroPlaying) accent.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.22f),
                                    spotColor = if (isHeroPlaying) accent.copy(alpha = 0.50f) else Color.Black.copy(alpha = 0.26f)
                                )
                                .clip(CircleShape)
                                .background(playBg)
                                .clickable(onClick = onTogglePlay),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isHeroPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isHeroPlaying) "暂停" else "播放",
                                tint = playInk,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(glassStrong)
                                .border(0.5.dp, glassRim, CircleShape)
                                .clickable(enabled = !generatingPodcast, onClick = onGeneratePodcast)
                                .padding(horizontal = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (generatingPodcast) {
                                CircularProgressIndicator(color = accent, strokeWidth = 1.8.dp, modifier = Modifier.size(13.dp))
                            } else {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                            }
                            Text(
                                text = if (generatingPodcast) "合成中..." else "换一期",
                                color = ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onOpenListen)
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("播客广场", color = muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = subtle, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // 中部双列：全部回正 0° · 通透毛玻璃无硬描边
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(144.dp)
                            .shadow(
                                elevation = if (isDark) 0.dp else 14.dp,
                                shape = RoundedCornerShape(24.dp),
                                ambientColor = Color(0xFF0F172A).copy(alpha = 0.08f),
                                spotColor = Color(0xFF0F172A).copy(alpha = 0.08f)
                            )
                            .clip(RoundedCornerShape(24.dp))
                            .background(glass)
                            .border(0.5.dp, glassRim, RoundedCornerShape(24.dp))
                            .clickable(onClick = onOpenStats)
                            .padding(15.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("今日听懂", color = muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = HonestPlaybackTracker.formatTotalListenShort(lifetimeStats.totalListenSeconds),
                                color = accent,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ThinProgressRing(
                                progress = goalProgress,
                                centerText = HonestPlaybackTracker.formatGoalProgress(listenedSec, goalMin).substringBefore(" /"),
                                trackColor = accentSoft,
                                indicatorColor = accent,
                                textColor = ink,
                                modifier = Modifier.size(62.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("目标 ${goalMin}m", color = ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("坚持 ${lifetimeStats.activeDays} 天", color = muted, fontSize = 11.sp)
                                Text("点开热力图", color = subtle, fontSize = 10.5.sp)
                            }
                        }
                    }

                    // 拍物识词卡（与左侧「今日听懂」同款轻玻璃外壳 + 56dp 同心圆角微缩图，彻底消除违和感）
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(144.dp)
                            .shadow(
                                elevation = if (isDark) 0.dp else 14.dp,
                                shape = RoundedCornerShape(24.dp),
                                ambientColor = Color(0xFF0F172A).copy(alpha = 0.08f),
                                spotColor = Color(0xFF0F172A).copy(alpha = 0.08f)
                            )
                            .clip(RoundedCornerShape(24.dp))
                            .background(glass)
                            .border(0.5.dp, glassRim, RoundedCornerShape(24.dp))
                            .clickable(onClick = onOpenPhoto)
                            .padding(15.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("拍物识词", color = muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(accentSoft),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CameraAlt,
                                    contentDescription = "直拍",
                                    tint = accent,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(0.6.dp, hairline, RoundedCornerShape(14.dp))
                            ) {
                                if (latestSnap != null && File(latestSnap.imagePath).exists()) {
                                    val ctx = LocalContext.current
                                    AsyncImage(
                                        model = remember(latestSnap.imagePath) {
                                            ImageRequest.Builder(ctx)
                                                .data(File(latestSnap.imagePath))
                                                .allowHardware(false)
                                                .build()
                                        },
                                        contentDescription = latestSnap.sceneSummaryEn,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    GinkgoPhotographyCanvas(modifier = Modifier.fillMaxSize())
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = latestPhotoVocab?.word ?: latestSnap?.sceneSummaryEn ?: "拍下眼前词",
                                    color = ink,
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = latestPhotoVocab?.zhMeaning ?: if (latestSnap != null) "点此再拍一张" else "实景即拍即学",
                                    color = muted,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 无外框「最近收下的表达」—— 直接铺在画布上，仅细发丝线分隔
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 26.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("最近收下的表达", color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (recentVocab.isNotEmpty()) {
                        Text(
                            text = if (recentVocab.size > 5) "全部 (${recentVocab.size})" else "长按可删",
                            color = subtle,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = recentVocab.size > 5, onClick = onShowAllVocab)
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (recentVocab.isEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenPhoto)
                            .padding(vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("拍下眼前的第一个画面", color = ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = subtle)
                    }
                }
            } else {
                val shown = recentVocab.take(5)
                itemsIndexed(shown, key = { _, item -> item.id }) { idx, card ->
                    val rowPlaying = isSpeaking && playingId == "vocab_${card.id}"
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onSpeakVocab(card) },
                                    onLongClick = { onLongPressVocab(card) }
                                )
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(card.word, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (card.ipa.isNotBlank()) {
                                        Spacer(modifier = Modifier.width(7.dp))
                                        Text(card.ipa, color = subtle, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, maxLines = 1)
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(card.zhMeaning, color = muted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(glass),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (rowPlaying) Icons.Rounded.Pause else Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = "朗读",
                                    tint = if (rowPlaying) accent else muted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        if (idx < shown.lastIndex) {
                            HorizontalDivider(thickness = 0.5.dp, color = hairline)
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// 方案 B：静谧杂志纸感流（Kinfolk / Things 3 / Apple Journal）
// =============================================================================
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TodayEditorialContent(
    isDark: Boolean,
    greeting: String,
    dateLabel: String,
    heroBadge: String,
    heroHostLine: String,
    heroTitle: String,
    isHeroPlaying: Boolean,
    generatingPodcast: Boolean,
    genStatus: String,
    listenedSec: Int,
    goalMin: Int,
    lifetimeStats: LifetimeStats,
    dueCount: Int,
    latestSnap: PhotoSnapEntity?,
    recentVocab: List<VocabCardEntity>,
    isSpeaking: Boolean,
    playingId: String?,
    isLiveCaptionRunning: Boolean,
    onTogglePlay: () -> Unit,
    onGeneratePodcast: () -> Unit,
    onOpenReview: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenPhoto: () -> Unit,
    onOpenListen: () -> Unit,
    onOpenLiveCaption: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleThemeWithReveal: (Offset) -> Unit,
    onShowAllVocab: () -> Unit,
    onSpeakVocab: (VocabCardEntity) -> Unit,
    onLongPressVocab: (VocabCardEntity) -> Unit
) {
    val bg = if (isDark) Color(0xFF111214) else Color(0xFFF6F4EF)
    val ink = if (isDark) Color(0xFFEFECE6) else Color(0xFF1C1917)
    val muted = if (isDark) Color(0xFF9A968E) else Color(0xFF666057)
    val subtle = if (isDark) Color(0xFF68645E) else Color(0xFF968F84)
    val rule = if (isDark) Color(0x1FEFECE6) else Color(0x1A1C1917)
    val ruleStrong = if (isDark) Color(0x3DEFECE6) else Color(0x381C1917)
    val matBg = if (isDark) Color(0xFF181A1D) else Color(0xFFFAF8F4)
    val accent = if (isDark) Color(0xFFB78C56) else Color(0xFF9A5B2A)
    val cobalt = if (isDark) Color(0xFF8EA8D6) else Color(0xFF1F4B99)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var themeBtnCenter by remember { mutableStateOf(Offset.Zero) }
    val latestPhotoVocab = remember(recentVocab) { recentVocab.firstOrNull { it.sourceType == "PHOTO" } }

    Box(modifier = Modifier.fillMaxSize().background(bg)) {
        // 极淡纸张纹理（零性能负担，营造真实刊物质感）
        PaperGrainCanvas(isDark = isDark, modifier = Modifier.fillMaxSize())

        LazyColumn(
            contentPadding = PaddingValues(
                top = statusTop + 12.dp,
                bottom = 118.dp,
                start = 22.dp,
                end = 22.dp
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            // 印刷报头细线
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$dateLabel · ECHO",
                        color = muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.6.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (isLiveCaptionRunning) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(cobalt.copy(alpha = 0.14f))
                                    .clickable(onClick = onOpenLiveCaption),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Subtitles,
                                    contentDescription = "返回实时字幕",
                                    tint = cobalt,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .onGloballyPositioned { coords ->
                                    val pos = coords.positionInRoot()
                                    themeBtnCenter = Offset(pos.x + coords.size.width / 2f, pos.y + coords.size.height / 2f)
                                }
                                .clickable { onToggleThemeWithReveal(themeBtnCenter) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = if (isDark) "切换浅色主题" else "切换深色主题",
                                tint = muted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onOpenSettings),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "设置",
                                tint = muted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.8.dp, color = ruleStrong)
                Text(
                    text = greeting,
                    color = ink,
                    fontFamily = FontFamily.Serif,
                    fontSize = 31.sp,
                    lineHeight = 36.sp,
                    letterSpacing = (-0.5).sp,
                    modifier = Modifier.padding(top = 14.dp, bottom = 16.dp)
                )
            }

            // Echo FM 每日杂志封面头条（上下细印刷分割线）
            item {
                HorizontalDivider(thickness = 0.7.dp, color = rule)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 精致杂志缩略封面（带装订压痕）
                    Box(
                        modifier = Modifier
                            .width(78.dp)
                            .height(98.dp)
                            .shadow(
                                elevation = 10.dp,
                                shape = RoundedCornerShape(4.dp),
                                ambientColor = Color.Black.copy(alpha = 0.22f),
                                spotColor = Color.Black.copy(alpha = 0.25f)
                            )
                            .clip(RoundedCornerShape(4.dp))
                            .border(0.5.dp, ruleStrong, RoundedCornerShape(4.dp))
                            .clickable(onClick = onTogglePlay)
                    ) {
                        MorningBlindsCoverCanvas(modifier = Modifier.fillMaxSize())
                        // 左侧 5dp 装订压痕
                        Box(
                            modifier = Modifier
                                .padding(start = 5.dp)
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color.Black.copy(alpha = 0.18f),
                                            Color.White.copy(alpha = 0.24f),
                                            Color.Black.copy(alpha = 0.06f)
                                        )
                                    )
                                )
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f).height(98.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AnimatedEqBars(color = accent, running = isHeroPlaying)
                                Text(
                                    text = heroBadge,
                                    color = accent,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.5.sp,
                                    letterSpacing = 1.2.sp,
                                    maxLines = 1
                                )
                            }
                            Spacer(modifier = Modifier.height(5.dp))
                            Text(
                                text = heroTitle,
                                color = ink,
                                fontFamily = FontFamily.Serif,
                                fontSize = 18.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable(onClick = onTogglePlay)
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = if (generatingPodcast) genStatus else heroHostLine,
                                color = muted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .height(30.dp)
                                    .clip(CircleShape)
                                    .background(ink)
                                    .clickable(onClick = onTogglePlay)
                                    .padding(horizontal = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (isHeroPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = bg,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = if (isHeroPlaying) "暂停" else "开听",
                                    color = bg,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Text(
                                text = if (generatingPodcast) "合成中" else "换一期",
                                color = muted,
                                fontSize = 11.5.sp,
                                textDecoration = TextDecoration.Underline,
                                modifier = Modifier.clickable(enabled = !generatingPodcast, onClick = onGeneratePodcast)
                            )
                            Text(
                                text = "广场",
                                color = subtle,
                                fontSize = 11.5.sp,
                                modifier = Modifier.clickable(onClick = onOpenListen)
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.7.dp, color = rule)
            }

            // 瑞士排版统计带（极简三栏，零厚重仪表盘盒子）
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EditorialStatCell(
                        label = "今日听懂",
                        value = HonestPlaybackTracker.formatGoalProgress(listenedSec, goalMin).substringBefore(" /"),
                        unit = "/ ${goalMin}m",
                        valueColor = ink,
                        labelColor = subtle,
                        unitColor = muted,
                        onClick = onOpenStats,
                        modifier = Modifier.weight(1f)
                    )
                    Box(modifier = Modifier.width(0.6.dp).height(26.dp).background(rule))
                    EditorialStatCell(
                        label = "累计总计",
                        value = HonestPlaybackTracker.formatTotalListenShort(lifetimeStats.totalListenSeconds),
                        unit = "",
                        valueColor = ink,
                        labelColor = subtle,
                        unitColor = muted,
                        onClick = onOpenStats,
                        modifier = Modifier.weight(1f).padding(start = 14.dp)
                    )
                    Box(modifier = Modifier.width(0.6.dp).height(26.dp).background(rule))
                    EditorialStatCell(
                        label = "待复盘",
                        value = "$dueCount",
                        unit = "条",
                        valueColor = cobalt,
                        labelColor = subtle,
                        unitColor = muted,
                        onClick = onOpenReview,
                        modifier = Modifier.weight(0.9f).padding(start = 14.dp)
                    )
                }
                HorizontalDivider(thickness = 0.7.dp, color = rule)
            }

            // Kinfolk 留白相纸框（彻底融入暖纸底，左微缩图 + 右衬线排版 + 墨色直拍按钮）
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(matBg)
                        .border(0.6.dp, ruleStrong, RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenPhoto)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(92.dp)
                            .height(74.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .border(0.5.dp, rule, RoundedCornerShape(4.dp))
                    ) {
                        if (latestSnap != null && File(latestSnap.imagePath).exists()) {
                            val ctx = LocalContext.current
                            AsyncImage(
                                model = remember(latestSnap.imagePath) {
                                    ImageRequest.Builder(ctx)
                                        .data(File(latestSnap.imagePath))
                                        .allowHardware(false)
                                        .build()
                                },
                                contentDescription = latestSnap.sceneSummaryEn,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            GinkgoPhotographyCanvas(modifier = Modifier.fillMaxSize())
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f).height(74.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "FIELD NOTE · 拍物识词",
                                color = accent,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.sp,
                                letterSpacing = 1.2.sp,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = latestPhotoVocab?.word ?: latestSnap?.sceneSummaryEn ?: "Golden Ginkgo",
                                color = ink,
                                fontFamily = FontFamily.Serif,
                                fontStyle = FontStyle.Italic,
                                fontSize = 15.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = latestPhotoVocab?.zhMeaning ?: "拍一拍记下眼前词",
                                color = muted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Row(
                                modifier = Modifier
                                    .height(26.dp)
                                    .clip(CircleShape)
                                    .background(ink)
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = bg, modifier = Modifier.size(11.dp))
                                Text("直拍", color = bg, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            // 无框纸面印刷排版表达列表
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = "COLLECTED · 最近收下",
                        color = muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.4.sp
                    )
                    Text(
                        text = if (recentVocab.size > 5) "ALL (${recentVocab.size})" else "${recentVocab.size}",
                        color = subtle,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        modifier = Modifier.clickable(enabled = recentVocab.size > 5, onClick = onShowAllVocab)
                    )
                }
                HorizontalDivider(thickness = 0.7.dp, color = rule)
            }

            if (recentVocab.isEmpty()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenPhoto)
                            .padding(vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("拍下第一张生活实景，收集你的词", color = muted, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = subtle)
                    }
                }
            } else {
                val shown = recentVocab.take(5)
                itemsIndexed(shown, key = { _, item -> item.id }) { idx, card ->
                    val rowPlaying = isSpeaking && playingId == "vocab_${card.id}"
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onSpeakVocab(card) },
                                    onLongClick = { onLongPressVocab(card) }
                                )
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = card.word,
                                        color = ink,
                                        fontFamily = FontFamily.Serif,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (card.ipa.isNotBlank()) {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(card.ipa, color = subtle, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1)
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(card.zhMeaning, color = muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(
                                imageVector = if (rowPlaying) Icons.Rounded.Pause else Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "朗读",
                                tint = if (rowPlaying) accent else muted,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        if (idx < shown.lastIndex) {
                            HorizontalDivider(thickness = 0.6.dp, color = rule)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorialStatCell(
    label: String,
    value: String,
    unit: String,
    valueColor: Color,
    labelColor: Color,
    unitColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.clickable(onClick = onClick)) {
        Text(label, color = labelColor, fontFamily = FontFamily.Monospace, fontSize = 9.5.sp, letterSpacing = 1.sp)
        Spacer(modifier = Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = valueColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (unit.isNotEmpty()) {
                Spacer(modifier = Modifier.width(3.dp))
                Text(unit, color = unitColor, fontSize = 11.sp, modifier = Modifier.padding(bottom = 1.dp))
            }
        }
    }
}

@Composable
private fun AnimatedEqBars(color: Color, running: Boolean) {
    val transition = rememberInfiniteTransition(label = "eq")
    val p1 by transition.animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq1"
    )
    val p2 by transition.animateFloat(
        initialValue = 0.85f, targetValue = 0.30f,
        animationSpec = infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq2"
    )
    val p3 by transition.animateFloat(
        initialValue = 0.45f, targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(370, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq3"
    )
    val levels = if (running) listOf(p1, p2, p3, (p1 + p3) * 0.5f) else listOf(0.42f, 0.72f, 0.50f, 0.82f)
    Row(
        modifier = Modifier.height(10.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        levels.forEach { lv ->
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height((10f * lv).dp)
                    .clip(CircleShape)
                    .background(if (running) color else color.copy(alpha = 0.45f))
            )
        }
    }
}

@Composable
private fun ThinProgressRing(
    progress: Float,
    centerText: String,
    trackColor: Color,
    indicatorColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.minDimension <= 1f) return@Canvas
            val strokePx = 4.2.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            drawArc(
                color = indicatorColor,
                startAngle = -90f,
                sweepAngle = 360f * progress.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
        Text(
            text = centerText,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun PaperGrainCanvas(isDark: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (size.minDimension <= 1f) return@Canvas
        val dotColor = if (isDark) Color.White.copy(alpha = 0.022f) else Color(0xFF1C1917).copy(alpha = 0.024f)
        val step = 18f
        var y = 0f
        while (y < size.height) {
            drawLine(color = dotColor, start = Offset(0f, y), end = Offset(size.width, y), strokeWidth = 0.6f)
            y += step
        }
    }
}

@Composable
private fun GinkgoPhotographyCanvas(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (size.minDimension <= 1f) return@Canvas
        val w = size.width
        val h = size.height
        // 暖秋黄昏天空渐变
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF2B425E), Color(0xFF6C849A), Color(0xFFD7B98E), Color(0xFF9E7442)),
                start = Offset.Zero,
                end = Offset(w, h)
            )
        )
        // 薄卷云丝
        val cloudColor = Color(0xFFFFFAF0).copy(alpha = 0.22f)
        drawOval(cloudColor, topLeft = Offset(w * 0.08f, h * 0.14f), size = Size(w * 0.34f, h * 0.06f))
        drawOval(cloudColor, topLeft = Offset(w * 0.36f, h * 0.21f), size = Size(w * 0.28f, h * 0.045f))
        // 逆光暖阳柔晕
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xD8FFF1C6), Color(0x5CF6C870), Color.Transparent),
                center = Offset(w * 0.72f, h * 0.30f),
                radius = w * 0.42f
            ),
            radius = w * 0.42f,
            center = Offset(w * 0.72f, h * 0.30f)
        )
        // 树干与枝条剪影
        val bark = Color(0x8F2A1F14)
        val trunk = Path().apply {
            moveTo(w * 0.68f, h)
            quadraticTo(w * 0.65f, h * 0.56f, w * 0.70f, h * 0.30f)
        }
        drawPath(trunk, bark, style = Stroke(width = w * 0.025f, cap = StrokeCap.Round))
        val branchL = Path().apply {
            moveTo(w * 0.67f, h * 0.60f)
            quadraticTo(w * 0.56f, h * 0.46f, w * 0.45f, h * 0.36f)
        }
        drawPath(branchL, bark, style = Stroke(width = w * 0.012f, cap = StrokeCap.Round))
        // 银杏金叶簇（确定性伪随机，每帧一致）
        val tones = listOf(
            Color(0xFFF5C443), Color(0xFFE8AE2C), Color(0xFFD89621),
            Color(0xFFFBE07D), Color(0xFFC9831B), Color(0xFFF2D063)
        )
        val rng = Random(42)
        repeat(88) { idx ->
            val angle = rng.nextDouble(0.0, 2 * PI)
            val dist = rng.nextDouble().pow(0.72) * (w * 0.32)
            val cx = (w * 0.68f + cos(angle) * dist * 1.15).toFloat()
            val cy = (h * 0.38f + sin(angle) * dist * 0.68).toFloat()
            if (cx > w * 0.25f && cy < h * 1.05f) {
                val r = (w * (0.014f + rng.nextFloat() * 0.026f))
                val col = tones[idx % tones.size].copy(alpha = 0.72f + rng.nextFloat() * 0.25f)
                rotate(degrees = rng.nextFloat() * 360f, pivot = Offset(cx, cy)) {
                    drawArc(
                        color = col,
                        startAngle = -42f,
                        sweepAngle = 84f,
                        useCenter = true,
                        topLeft = Offset(cx - r, cy - r),
                        size = Size(r * 2f, r * 2f)
                    )
                }
            }
        }
    }
}

@Composable
private fun MorningBlindsCoverCanvas(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (size.minDimension <= 1f) return@Canvas
        val w = size.width
        val h = size.height
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFFEFE6D7), Color(0xFFCFBC9F), Color(0xFF8A6949)),
                start = Offset.Zero,
                end = Offset(w, h)
            )
        )
        rotate(degrees = -22f, pivot = Offset(w * 0.5f, h * 0.5f)) {
            var y = -h * 0.2f
            while (y < h * 1.3f) {
                drawRect(
                    color = Color(0xFFFFF9E4).copy(alpha = 0.42f),
                    topLeft = Offset(-w * 0.4f, y),
                    size = Size(w * 1.8f, h * 0.055f)
                )
                y += h * 0.115f
            }
        }
        // 杯影与陶瓷咖啡杯
        drawOval(
            color = Color(0x3D3C2616),
            topLeft = Offset(w * 0.34f, h * 0.72f),
            size = Size(w * 0.48f, h * 0.09f)
        )
        drawArc(
            color = Color(0xFFEFE7D8),
            startAngle = -80f,
            sweepAngle = 160f,
            useCenter = false,
            topLeft = Offset(w * 0.62f, h * 0.56f),
            size = Size(w * 0.18f, h * 0.14f),
            style = Stroke(width = w * 0.036f, cap = StrokeCap.Round)
        )
        drawRoundRect(
            brush = Brush.horizontalGradient(listOf(Color(0xFFF7F1E5), Color(0xFFDDD0BA))),
            topLeft = Offset(w * 0.44f, h * 0.49f),
            size = Size(w * 0.27f, h * 0.25f),
            cornerRadius = CornerRadius(w * 0.05f, w * 0.05f)
        )
        drawOval(
            color = Color(0xFF75492B),
            topLeft = Offset(w * 0.44f, h * 0.475f),
            size = Size(w * 0.27f, h * 0.045f)
        )
    }
}

@Composable
private fun CompactStat(label: String, value: String) {
    val colors = EchoTheme.colors
    Column {
        Text(value, color = colors.ink, fontFamily = FontFamily.Monospace, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(label, color = colors.subtleInk, fontSize = 11.5.sp)
    }
}

private fun parseTranscriptPairs(jsonStr: String): List<Pair<String, String>> {
    return try {
        val arr = Json.parseToJsonElement(jsonStr).jsonArray
        arr.mapNotNull { el ->
            val obj = el.jsonObject
            val en = obj["en"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val zh = obj["zh"]?.jsonPrimitive?.content ?: ""
            en to zh
        }
    } catch (_: Exception) {
        emptyList()
    }
}
