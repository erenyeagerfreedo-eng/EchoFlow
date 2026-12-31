package com.echoflow.app.ui.navigation

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlin.math.hypot
import com.echoflow.app.BuildConfig
import com.echoflow.app.EchoApplication
import com.echoflow.app.MainActivity
import com.echoflow.app.data.audio.OfflineModelManager
import com.echoflow.app.data.caption.LiveCaptionBus
import com.echoflow.app.data.update.AppUpdateManager
import com.echoflow.app.data.update.UpdateInfo
import com.echoflow.app.service.EchoPlaybackBus
import com.echoflow.app.ui.components.AppUpdateDialog
import com.echoflow.app.ui.components.BilingualCacheGuideDialog
import com.echoflow.app.ui.components.FullScreenLyricsSheet
import com.echoflow.app.ui.components.GlobalMiniPlayerOverlay
import com.echoflow.app.ui.components.OfflineModelDialog
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.LifetimeStats
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.ui.screens.BuddySpeakScreen
import com.echoflow.app.ui.screens.ListenHubScreen
import com.echoflow.app.ui.screens.LiveCaptionScreen
import com.echoflow.app.ui.screens.PhotoDetailScreen
import com.echoflow.app.ui.screens.PhotoSnapScreen
import com.echoflow.app.ui.screens.RecordingDetailScreen
import com.echoflow.app.ui.screens.SettingsScreen
import com.echoflow.app.ui.screens.TodayScreen
import com.echoflow.app.ui.theme.EchoFlowTheme
import com.echoflow.app.ui.theme.EchoTheme
import com.echoflow.app.util.CrashLogger
import kotlinx.coroutines.launch
import java.time.YearMonth

enum class MainTab(val label: String, val icon: ImageVector) {
    TODAY("今日", Icons.Rounded.WbSunny),
    LISTEN("随身听", Icons.Rounded.Headphones),
    BUDDY("口语", Icons.Rounded.Mic),
    PHOTO("识物", Icons.Rounded.CameraAlt)
}

private sealed interface OverlayRoute {
    data object None : OverlayRoute
    data object Settings : OverlayRoute
    data object LiveCaption : OverlayRoute
    data class AudioDetail(val entry: AudioEntryEntity) : OverlayRoute
    data class PhotoDetail(val snapId: Long) : OverlayRoute
}

@Composable
fun EchoAppRoot(
    app: EchoApplication,
    pendingLaunchRoute: String?,
    onLaunchRouteConsumed: () -> Unit
) {
    val settingsLoaded by app.settings.settingsFlow.collectAsState(initial = null)
    val settings = settingsLoaded ?: AppSettings()
    val dao = remember { app.database.echoDao() }
    val monthKey = remember { YearMonth.now().toString() }

    val activities by dao.observeRecentActivity().collectAsState(initial = emptyList())
    val lifetimeStats by dao.observeLifetimeStats().collectAsState(initial = LifetimeStats())
    val audioEntries by dao.observeAudioEntries().collectAsState(initial = emptyList())
    val snaps by dao.observePhotoSnaps().collectAsState(initial = emptyList())
    val recentVocab by dao.observeAllVocab().collectAsState(initial = emptyList())
    val memories by dao.observeMemories().collectAsState(initial = emptyList())
    val monthlyUsage by dao.observeUsageForMonth(monthKey).collectAsState(initial = emptyList())
    val dueVocab by dao.observeDueVocab(System.currentTimeMillis()).collectAsState(initial = emptyList())
    val liveCaptionState by LiveCaptionBus.state.collectAsState()
    val playback by EchoPlaybackBus.state.collectAsState()
    var miniPlayerExpanded by remember { mutableStateOf(false) }
    var showFullScreenLyrics by remember { mutableStateOf(false) }

    // Android 13+ 动态申请通知权限，确保系统下拉控制中心与通知栏媒体卡片正常显示
    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    var askedNotifOnce by remember { mutableStateOf(false) }
    LaunchedEffect(playback.audioSource) {
        if (playback.audioSource.isNotBlank() && !askedNotifOnce && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askedNotifOnce = true
            val granted = ContextCompat.checkSelfPermission(
                app,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching { notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
    }

    var showFirstRunApiPrompt by remember { mutableStateOf(false) }
    var showOfflineModelPrompt by remember { mutableStateOf(false) }
    var showBilingualCacheGuide by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var didAutoCheckUpdate by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        app.tts.prewarm()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            AppUpdateManager.cleanupOldApks(app, BuildConfig.VERSION_NAME)
        }
    }
    LaunchedEffect(settingsLoaded) {
        val loaded = settingsLoaded ?: return@LaunchedEffect
        if (!loaded.hasSeenApiOnboarding && !loaded.hasTextKey()) {
            showFirstRunApiPrompt = true
        } else if (!loaded.hasDismissedModelPrompt && !OfflineModelManager.isAllReady(app)) {
            showOfflineModelPrompt = true
        }
        if (!didAutoCheckUpdate) {
            didAutoCheckUpdate = true
            val now = System.currentTimeMillis()
            if (now - loaded.lastUpdateCheckMs >= AppUpdateManager.AUTO_CHECK_INTERVAL_MS) {
                app.settings.setLastUpdateCheckMs(now)
                AppUpdateManager.checkForUpdate(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                    .onSuccess { info ->
                        if (info != null && info.versionName != loaded.ignoredUpdateVersion) {
                            availableUpdate = info
                        }
                    }
            }
        }
    }
    LaunchedEffect(settings.ttsSpeed, settings.voiceId) {
        app.tts.updateVoiceAndSpeed(settings.voiceId, settings.ttsSpeed)
    }

    val baseDarkTheme = when (settings.themeMode) {
        "LIGHT" -> false
        "DARK" -> true
        else -> isSystemInDarkTheme()
    }
    var pendingDarkOverride by remember { mutableStateOf<Boolean?>(null) }
    val darkTheme = pendingDarkOverride ?: baseDarkTheme
    LaunchedEffect(baseDarkTheme) {
        if (pendingDarkOverride == baseDarkTheme) pendingDarkOverride = null
    }

    val hostView = LocalView.current
    SideEffect {
        val window = (hostView.context as? Activity)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, hostView)
        controller.isAppearanceLightStatusBars = !darkTheme
        controller.isAppearanceLightNavigationBars = !darkTheme
    }

    val rootGraphicsLayer = rememberGraphicsLayer()
    var isRevealing by remember { mutableStateOf(false) }
    var revealSnapshot by remember { mutableStateOf<ImageBitmap?>(null) }
    var revealCenter by remember { mutableStateOf(Offset.Zero) }
    val revealProgress = remember { Animatable(1f) }

    var currentTab by remember { mutableStateOf(MainTab.TODAY) }
    var overlayRoute by remember { mutableStateOf<OverlayRoute>(OverlayRoute.None) }
    var buddyPhotoContext by remember { mutableStateOf<String?>(null) }
    var autoPlayPodcast by remember { mutableStateOf(false) }

    // CRITICAL FIX: System Back button collapses mini-player, then pops overlays & tabs instead of quitting app!
    BackHandler(enabled = showFullScreenLyrics || miniPlayerExpanded || overlayRoute !is OverlayRoute.None || currentTab != MainTab.TODAY) {
        when {
            showFullScreenLyrics -> showFullScreenLyrics = false
            miniPlayerExpanded -> miniPlayerExpanded = false
            overlayRoute !is OverlayRoute.None -> overlayRoute = OverlayRoute.None
            currentTab != MainTab.TODAY -> currentTab = MainTab.TODAY
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val showToast: (String) -> Unit = { msg ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    val triggerThemeReveal: (Offset) -> Unit = { originPx ->
        if (!isRevealing) {
            isRevealing = true
            scope.launch {
                try {
                    val captured = runCatching { rootGraphicsLayer.toImageBitmap() }.getOrNull()
                    val targetDark = !darkTheme
                    val fallbackCenter = if (originPx == Offset.Zero) {
                        Offset(hostView.width * 0.86f, hostView.height * 0.08f)
                    } else originPx

                    // 先归零圆半径，再切换主题与挂上旧帧快照，彻底杜绝首帧闪烁
                    revealProgress.snapTo(0f)
                    revealCenter = fallbackCenter
                    revealSnapshot = captured
                    pendingDarkOverride = targetDark
                    launch {
                        app.settings.setThemeMode(if (targetDark) "DARK" else "LIGHT")
                    }

                    if (captured != null) {
                        revealProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = 560,
                                easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
                            )
                        )
                    }
                } finally {
                    revealSnapshot = null
                    isRevealing = false
                }
            }
        }
    }

    LaunchedEffect(pendingLaunchRoute) {
        when (pendingLaunchRoute) {
            MainActivity.ROUTE_PHOTO -> {
                overlayRoute = OverlayRoute.None
                currentTab = MainTab.PHOTO
                onLaunchRouteConsumed()
            }
            MainActivity.ROUTE_TODAY_PODCAST -> {
                overlayRoute = OverlayRoute.None
                currentTab = MainTab.TODAY
                autoPlayPodcast = true
                onLaunchRouteConsumed()
            }
            MainActivity.ROUTE_LIVE_CAPTION -> {
                overlayRoute = OverlayRoute.LiveCaption
                onLaunchRouteConsumed()
            }
        }
    }

    var crashLog by remember { mutableStateOf(CrashLogger.peek(app)) }
    val clipboard = LocalClipboardManager.current

    EchoFlowTheme(darkTheme = darkTheme) {
        val colors = EchoTheme.colors
        val isTodayVisible = currentTab == MainTab.TODAY && overlayRoute is OverlayRoute.None
        val targetStatusBg = when {
            isTodayVisible -> if (darkTheme) Color(0xFF0A0D14) else Color(0xFFF5F6FA)
            else -> colors.canvas
        }
        val animatedStatusBg by animateColorAsState(
            targetValue = targetStatusBg,
            animationSpec = tween(280),
            label = "status_bg"
        )
        // 扩散期间直接使用目标底色，避免底色渐变与圆形扩散互相打架
        val statusBg = if (revealSnapshot != null) targetStatusBg else animatedStatusBg

        crashLog?.let { logText ->
            AlertDialog(
                onDismissRequest = {
                    CrashLogger.clear(app)
                    crashLog = null
                },
                containerColor = colors.surface,
                titleContentColor = colors.ink,
                textContentColor = colors.muted,
                title = { Text("上次运行遇到异常", fontWeight = FontWeight.SemiBold) },
                text = {
                    Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            text = logText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val diag = AppUpdateManager.buildDiagnosticSummary(app)
                        clipboard.setText(AnnotatedString("$diag\n\n$logText"))
                        CrashLogger.clear(app)
                        crashLog = null
                        showToast("已复制异常日志与设备信息")
                    }) {
                        Text("复制日志", color = colors.accent, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        CrashLogger.clear(app)
                        crashLog = null
                    }) {
                        Text("忽略", color = colors.muted)
                    }
                }
            )
        }

        // 仅新装首次启动出现一次的 API 引导窗（关闭或去配置后永久不再弹出）
        if (showFirstRunApiPrompt && crashLog == null) {
            AlertDialog(
                onDismissRequest = {
                    showFirstRunApiPrompt = false
                    scope.launch { app.settings.markApiOnboardingSeen() }
                },
                containerColor = colors.surface,
                titleContentColor = colors.ink,
                textContentColor = colors.muted,
                title = { Text("先配一个 API Key 吗？", fontWeight = FontWeight.SemiBold) },
                text = {
                    Text(
                        text = "随身听、实时字幕与中英双语语音包免费离线直接用。填一个 Key 后软件会自动匹配模型，解锁拍照识物和口语老友。",
                        lineHeight = 20.sp
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showFirstRunApiPrompt = false
                        scope.launch { app.settings.markApiOnboardingSeen() }
                        overlayRoute = OverlayRoute.Settings
                    }) {
                        Text("去配置 API Key", color = colors.cobalt, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showFirstRunApiPrompt = false
                        scope.launch { app.settings.markApiOnboardingSeen() }
                    }) {
                        Text("先逛逛（不再提示）", color = colors.muted)
                    }
                }
            )
        }

        val pendingUpdate = availableUpdate
        if (pendingUpdate != null && crashLog == null && !showFirstRunApiPrompt) {
            AppUpdateDialog(
                info = pendingUpdate,
                onDismiss = { availableUpdate = null },
                onIgnoreVersion = { ver ->
                    scope.launch { app.settings.setIgnoredUpdateVersion(ver) }
                    availableUpdate = null
                },
                onShowToast = showToast
            )
        }

        if (showOfflineModelPrompt && crashLog == null && !showFirstRunApiPrompt && pendingUpdate == null) {
            OfflineModelDialog(
                tts = app.tts,
                onDismiss = {
                    showOfflineModelPrompt = false
                    scope.launch { app.settings.markModelPromptDismissed() }
                },
                onCompleted = { showOfflineModelPrompt = false },
                onShowToast = showToast
            )
        }

        if (showBilingualCacheGuide && playback.audioSource.isNotBlank()) {
            BilingualCacheGuideDialog(
                playback = playback,
                audioEntries = audioEntries,
                settings = settings,
                dao = dao,
                onDismiss = { showBilingualCacheGuide = false },
                onOpenDetail = { entry ->
                    miniPlayerExpanded = false
                    overlayRoute = OverlayRoute.AudioDetail(entry)
                },
                onShowToast = showToast
            )
        }

        Box(modifier = Modifier.fillMaxSize()) {
            // 实际主内容层，独立录制到 GPU GraphicsLayer 供圆形扩散无缝抓屏（100% 兼容 Hardware Bitmap）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        rootGraphicsLayer.record {
                            this@drawWithContent.drawContent()
                        }
                        drawLayer(rootGraphicsLayer)
                    }
                    .background(statusBg)
            ) {
            // Main 4-tab viewport with smooth directional AnimatedContent transitions
            Box(modifier = Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        val goingRight = targetState.ordinal >= initialState.ordinal
                        val enterOffset: (Int) -> Int = { w -> if (goingRight) w / 6 else -w / 6 }
                        val exitOffset: (Int) -> Int = { w -> if (goingRight) -w / 9 else w / 9 }
                        (slideInHorizontally(
                            animationSpec = tween(280, easing = FastOutSlowInEasing),
                            initialOffsetX = enterOffset
                        ) + fadeIn(tween(240))) togetherWith (slideOutHorizontally(
                            animationSpec = tween(220, easing = FastOutSlowInEasing),
                            targetOffsetX = exitOffset
                        ) + fadeOut(tween(170)))
                    },
                    label = "tab_transition"
                ) { tab ->
                    when (tab) {
                        MainTab.TODAY -> TodayScreen(
                            settings = settings,
                            activities = activities,
                            lifetimeStats = lifetimeStats,
                            audioEntries = audioEntries,
                            recentVocab = recentVocab,
                            dueVocab = dueVocab,
                            latestSnap = snaps.firstOrNull(),
                            isLiveCaptionRunning = liveCaptionState.isRunning,
                            dao = dao,
                            apiClient = app.apiClient,
                            tts = app.tts,
                            autoPlayTrigger = autoPlayPodcast,
                            onAutoPlayConsumed = { autoPlayPodcast = false },
                            onOpenSettings = { overlayRoute = OverlayRoute.Settings },
                            onOpenLiveCaption = { overlayRoute = OverlayRoute.LiveCaption },
                            onOpenPhoto = { currentTab = MainTab.PHOTO },
                            onOpenPhotoDetail = { snapId -> overlayRoute = OverlayRoute.PhotoDetail(snapId) },
                            onOpenListen = { currentTab = MainTab.LISTEN },
                            onOpenAudioDetail = { entry -> overlayRoute = OverlayRoute.AudioDetail(entry) },
                            onToggleThemeWithReveal = triggerThemeReveal,
                            onShowToast = showToast
                        )
                        MainTab.LISTEN -> Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(colors.canvas)
                                .windowInsetsPadding(WindowInsets.statusBars)
                        ) {
                            ListenHubScreen(
                                settings = settings,
                                settingsRepo = app.settings,
                                audioEntries = audioEntries,
                                isLiveCaptionRunning = liveCaptionState.isRunning,
                                dao = dao,
                                tts = app.tts,
                                onOpenLiveCaption = { overlayRoute = OverlayRoute.LiveCaption },
                                onOpenAudioDetail = { entry -> overlayRoute = OverlayRoute.AudioDetail(entry) },
                                onShowToast = showToast
                            )
                        }
                        MainTab.BUDDY -> Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(colors.canvas)
                                .windowInsetsPadding(WindowInsets.statusBars)
                        ) {
                            BuddySpeakScreen(
                                settings = settings,
                                memories = memories,
                                photoContext = buddyPhotoContext,
                                onPhotoContextConsumed = { buddyPhotoContext = null },
                                dao = dao,
                                settingsRepo = app.settings,
                                apiClient = app.apiClient,
                                tts = app.tts,
                                onShowToast = showToast
                            )
                        }
                        MainTab.PHOTO -> Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(colors.canvas)
                                .windowInsetsPadding(WindowInsets.statusBars)
                        ) {
                            PhotoSnapScreen(
                                settings = settings,
                                snaps = snaps,
                                dao = dao,
                                apiClient = app.apiClient,
                                tts = app.tts,
                                onSnapOpened = { snapId -> overlayRoute = OverlayRoute.PhotoDetail(snapId) },
                                onPracticeWithPhoto = { ctx ->
                                    buddyPhotoContext = ctx
                                    currentTab = MainTab.BUDDY
                                },
                                onShowToast = showToast
                            )
                        }
                    }
                }
            }

            // Smoothly fading scrim behind expanded mini-player card
            val scrimAlpha by animateFloatAsState(
                targetValue = if (overlayRoute is OverlayRoute.None && currentTab != MainTab.PHOTO && currentTab != MainTab.BUDDY && miniPlayerExpanded && playback.audioSource.isNotBlank()) {
                    if (darkTheme) 0.56f else 0.28f
                } else 0f,
                animationSpec = tween(220),
                label = "mini_scrim_alpha"
            )
            if (scrimAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = scrimAlpha))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { miniPlayerExpanded = false }
                )
            }

            // Global floating mini-player (Dark Moon Phase / Light Dawn Sun) + bottom dock
            // Auto-hide mini-player on PHOTO tab so shutter & word cards are never blocked
            if (overlayRoute is OverlayRoute.None) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)
                ) {
                    if (currentTab != MainTab.PHOTO && currentTab != MainTab.BUDDY && playback.audioSource.isNotBlank()) {
                        GlobalMiniPlayerOverlay(
                            playback = playback,
                            expanded = miniPlayerExpanded,
                            onExpandedChange = { miniPlayerExpanded = it },
                            onOpenTranscript = {
                                miniPlayerExpanded = false
                                overlayRoute = OverlayRoute.AudioDetail(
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
                            },
                            onSpeedPersist = { newSpeed ->
                                scope.launch { app.settings.setTtsSpeed(newSpeed) }
                            },
                            onRequestBilingualCache = {
                                val task = com.echoflow.app.data.podcast.EpisodeCachePipeline.taskFor(
                                    playback.audioSource,
                                    playback.title
                                )
                                if (task != null && task.phase != com.echoflow.app.data.podcast.CacheTaskPhase.ERROR) {
                                    showToast("正在后台生成双语（${task.statusText}），完成后自动开启")
                                } else if (miniPlayerExpanded) {
                                    showToast("未缓存双语字幕，已切回纯英 · 点下方「一键缓存」即可开启")
                                } else {
                                    showToast("未缓存双语字幕，已切回纯英")
                                    showBilingualCacheGuide = true
                                }
                            },
                            onOpenFullScreenLyrics = {
                                miniPlayerExpanded = false
                                showFullScreenLyrics = true
                            }
                        )
                    }
                    LiquidGlassBottomNav(
                        currentTab = currentTab,
                        onSelect = { tab ->
                            miniPlayerExpanded = false
                            currentTab = tab
                        }
                    )
                }
            }

            if (showFullScreenLyrics && playback.audioSource.isNotBlank()) {
                FullScreenLyricsSheet(
                    playback = playback,
                    onClose = { showFullScreenLyrics = false },
                    onToggleMode = { wantBilingual ->
                        if (wantBilingual && !playback.hasBilingualTranscript) {
                            com.echoflow.app.service.EchoPlaybackService.setBilingualMode(app, false)
                            showToast("未缓存双语字幕，已切回纯英")
                        } else {
                            com.echoflow.app.service.EchoPlaybackService.setBilingualMode(app, wantBilingual)
                        }
                    }
                )
            }

            // iOS-grade push/pop detail screen layer
            AnimatedContent(
                targetState = overlayRoute,
                transitionSpec = {
                    if (targetState !is OverlayRoute.None && initialState is OverlayRoute.None) {
                        (slideInHorizontally(
                            animationSpec = tween(300, easing = FastOutSlowInEasing),
                            initialOffsetX = { it }
                        ) + fadeIn(tween(220))) togetherWith fadeOut(tween(180))
                    } else if (targetState is OverlayRoute.None && initialState !is OverlayRoute.None) {
                        fadeIn(tween(180)) togetherWith (slideOutHorizontally(
                            animationSpec = tween(260, easing = FastOutSlowInEasing),
                            targetOffsetX = { it }
                        ) + fadeOut(tween(200)))
                    } else {
                        fadeIn(tween(200)) togetherWith fadeOut(tween(160))
                    }
                },
                label = "overlay_push_pop"
            ) { route ->
                when (route) {
                    is OverlayRoute.None -> Unit
                    is OverlayRoute.Settings -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.canvas)
                            .windowInsetsPadding(WindowInsets.statusBars)
                    ) {
                        SettingsScreen(
                            settings = settings,
                            monthlyUsage = monthlyUsage,
                            settingsRepo = app.settings,
                            apiClient = app.apiClient,
                            tts = app.tts,
                            onFoundUpdate = { availableUpdate = it },
                            onBack = { overlayRoute = OverlayRoute.None },
                            onShowToast = showToast
                        )
                    }
                    is OverlayRoute.LiveCaption -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.canvas)
                            .windowInsetsPadding(WindowInsets.statusBars)
                    ) {
                        LiveCaptionScreen(
                            settings = settings,
                            settingsRepo = app.settings,
                            apiClient = app.apiClient,
                            onBack = { overlayRoute = OverlayRoute.None },
                            onShowToast = showToast
                        )
                    }
                    is OverlayRoute.AudioDetail -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.canvas)
                            .windowInsetsPadding(WindowInsets.statusBars)
                    ) {
                        RecordingDetailScreen(
                            entry = route.entry,
                            settings = settings,
                            dao = dao,
                            tts = app.tts,
                            onBack = { overlayRoute = OverlayRoute.None },
                            onShowToast = showToast
                        )
                    }
                    is OverlayRoute.PhotoDetail -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.canvas)
                            .windowInsetsPadding(WindowInsets.statusBars)
                    ) {
                        PhotoDetailScreen(
                            snapId = route.snapId,
                            settings = settings,
                            dao = dao,
                            tts = app.tts,
                            onBack = { overlayRoute = OverlayRoute.None },
                            onPracticeWithPhoto = { ctx ->
                                buddyPhotoContext = ctx
                                overlayRoute = OverlayRoute.None
                                currentTab = MainTab.BUDDY
                            }
                        )
                    }
                }
            }

            // Anchor Snackbar at TOP on Camera screen so it NEVER covers the shutter button!
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(if (currentTab == MainTab.PHOTO && overlayRoute is OverlayRoute.None) Alignment.TopCenter else Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(
                        top = if (currentTab == MainTab.PHOTO && overlayRoute is OverlayRoute.None) 62.dp else 0.dp,
                        bottom = if (currentTab == MainTab.PHOTO && overlayRoute is OverlayRoute.None) 0.dp
                        else if (overlayRoute is OverlayRoute.None) 86.dp else 20.dp,
                        start = 20.dp,
                        end = 20.dp
                    )
            ) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = if (darkTheme) Color(0xFF222229) else Color(0xFF111115),
                    contentColor = Color(0xFFF5F5F7),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)
                )
            }
            }

            // 按钮中心圆形扩散揭示动效层（Circular Reveal Theme Transition）
            val snap = revealSnapshot
            if (snap != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (size.minDimension <= 1f) return@Canvas
                    val w = size.width
                    val h = size.height
                    val cx = revealCenter.x.coerceIn(0f, w)
                    val cy = revealCenter.y.coerceIn(0f, h)
                    val maxRadius = maxOf(
                        hypot(cx, cy),
                        hypot(w - cx, cy),
                        hypot(cx, h - cy),
                        hypot(w - cx, h - cy)
                    )
                    val curRadius = (maxRadius * revealProgress.value).coerceAtLeast(1f)
                    val holePath = Path().apply {
                        addOval(Rect(center = Offset(cx, cy), radius = curRadius))
                    }
                    clipPath(holePath, clipOp = ClipOp.Difference) {
                        drawImage(
                            image = snap,
                            dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
                        )
                    }
                    drawCircle(
                        color = if (darkTheme) Color(0x667EB3FF) else Color(0x552B5CE6),
                        radius = curRadius,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.6.dp.toPx())
                    )
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassBottomNav(
    currentTab: MainTab,
    paperMode: Boolean = false,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    val haptic = LocalHapticFeedback.current
    val tabs = MainTab.entries

    val shellBrush = Brush.verticalGradient(
        colors = if (paperMode) {
            if (colors.isDark) listOf(Color(0xEB1A1B1E), Color(0xF2151619))
            else listOf(Color(0xF2FAF8F4), Color(0xECF5F2EB))
        } else if (colors.isDark) {
            listOf(Color(0xDC1E212C), Color(0xF010121A))
        } else {
            listOf(Color(0xDBE9ECF4), Color(0xE6E0E4EE))
        }
    )

    val shellBorderBrush = Brush.verticalGradient(
        colors = if (paperMode) {
            if (colors.isDark) listOf(Color(0x1FFFFFFF), Color(0x0DFFFFFF))
            else listOf(Color(0x1E1C1917), Color(0x141C1917))
        } else if (colors.isDark) {
            listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.05f))
        } else {
            listOf(Color.White.copy(alpha = 0.92f), Color(0xFF0F172A).copy(alpha = 0.07f))
        }
    )

    val lensBrush = Brush.verticalGradient(
        colors = if (paperMode) {
            if (colors.isDark) listOf(Color(0x1EFFFFFF), Color(0x14FFFFFF))
            else listOf(Color(0x161C1917), Color(0x0F1C1917))
        } else if (colors.isDark) {
            listOf(Color.White.copy(alpha = 0.19f), Color.White.copy(alpha = 0.07f))
        } else {
            listOf(Color(0xFFFFFFFF), Color(0xFFF7F9FD))
        }
    )

    val lensBorderBrush = Brush.verticalGradient(
        colors = if (paperMode) {
            if (colors.isDark) listOf(Color(0x22FFFFFF), Color(0x08FFFFFF))
            else listOf(Color(0x161C1917), Color(0x081C1917))
        } else if (colors.isDark) {
            listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.06f))
        } else {
            listOf(Color.White, Color(0xFF0F172A).copy(alpha = 0.04f))
        }
    )

    val selectedTint = if (paperMode) {
        if (colors.isDark) Color(0xFFF5F3EE) else Color(0xFF1C1917)
    } else colors.cobalt

    val unselectedTint = if (paperMode) {
        if (colors.isDark) Color(0xFF8B877E) else Color(0xFF857F75)
    } else if (colors.isDark) Color(0x8FF5F5F7) else Color(0x8A09090B)

    val selectedTextTint = if (paperMode) {
        if (colors.isDark) Color(0xFFF5F3EE) else Color(0xFF1C1917)
    } else if (colors.isDark) Color.White else Color(0xFF09090B)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .shadow(
                elevation = if (colors.isDark) 22.dp else 18.dp,
                shape = CircleShape,
                ambientColor = if (colors.isDark) Color.Black.copy(alpha = 0.55f) else Color(0xFF0F172A).copy(alpha = 0.14f),
                spotColor = if (colors.isDark) Color.Black.copy(alpha = 0.65f) else Color(0xFF0F172A).copy(alpha = 0.16f)
            )
            .clip(CircleShape)
            .background(shellBrush)
            .border(0.75.dp, shellBorderBrush, CircleShape)
            .padding(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { tab ->
                val selected = tab == currentTab
                val itemWeight by animateFloatAsState(
                    targetValue = if (selected) 2.1f else 1.0f,
                    animationSpec = spring(dampingRatio = 0.76f, stiffness = 440f),
                    label = "nav_weight_${tab.name}"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (selected) selectedTint else unselectedTint,
                    animationSpec = tween(200),
                    label = "nav_icon_tint_${tab.name}"
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (selected) 1.08f else 1.0f,
                    animationSpec = spring(dampingRatio = 0.62f, stiffness = 480f),
                    label = "nav_icon_scale_${tab.name}"
                )

                Box(
                    modifier = Modifier
                        .weight(itemWeight)
                        .fillMaxHeight()
                        .then(
                            if (selected) {
                                Modifier
                                    .shadow(
                                        elevation = if (colors.isDark) 8.dp else 6.dp,
                                        shape = CircleShape,
                                        ambientColor = if (colors.isDark) Color(0xFF60A5FA).copy(alpha = 0.25f) else Color(0xFF0F172A).copy(alpha = 0.14f),
                                        spotColor = if (colors.isDark) Color(0xFF60A5FA).copy(alpha = 0.22f) else Color(0xFF0F172A).copy(alpha = 0.12f)
                                    )
                                    .clip(CircleShape)
                                    .background(lensBrush)
                                    .border(0.75.dp, lensBorderBrush, CircleShape)
                            } else {
                                Modifier.clip(CircleShape)
                            }
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (!selected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(tab)
                            }
                        }
                        .padding(horizontal = if (selected) 12.dp else 0.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = iconTint,
                            modifier = Modifier
                                .size(20.dp)
                                .scale(iconScale)
                        )
                        androidx.compose.animation.AnimatedVisibility(
                            visible = selected,
                            enter = fadeIn(tween(180)) + androidx.compose.animation.expandHorizontally(
                                animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f)
                            ),
                            exit = fadeOut(tween(100)) + androidx.compose.animation.shrinkHorizontally(
                                animationSpec = tween(160)
                            )
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = tab.label,
                                    color = selectedTextTint,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
