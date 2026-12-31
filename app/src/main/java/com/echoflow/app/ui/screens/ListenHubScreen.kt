package com.echoflow.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.audio.ChineseVoiceSpeaker
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.local.AudioEntryEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.podcast.PodcastCategory
import com.echoflow.app.data.podcast.PodcastFeed
import com.echoflow.app.data.podcast.RssEpisode
import com.echoflow.app.data.podcast.RssPodcastClient
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.data.settings.PlaybackPositionStore
import com.echoflow.app.data.settings.SettingsRepository
import com.echoflow.app.service.EchoPlaybackBus
import com.echoflow.app.service.EchoPlaybackService
import com.echoflow.app.ui.components.CollapsingLargeTopBar
import com.echoflow.app.ui.components.EdgeFadingLazyRow
import com.echoflow.app.ui.components.ElasticUnderlineTabs
import com.echoflow.app.ui.components.InsetDivider
import com.echoflow.app.ui.components.InsetGroupedSection
import com.echoflow.app.ui.components.MorphingSearchPill
import com.echoflow.app.ui.components.PodcastEditorialCover
import com.echoflow.app.ui.components.pressScale
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListenHubScreen(
    settings: AppSettings,
    settingsRepo: SettingsRepository,
    audioEntries: List<AudioEntryEntity>,
    isLiveCaptionRunning: Boolean,
    dao: EchoDao,
    tts: TtsSpeaker,
    onOpenLiveCaption: () -> Unit,
    onOpenAudioDetail: (AudioEntryEntity) -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = EchoTheme.colors
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val playback by EchoPlaybackBus.state.collectAsState()
    val isTtsSpeaking by tts.isSpeaking.collectAsState()
    val ttsPlayingId by tts.currentPlayingId.collectAsState()
    val chineseSpeaker = remember { ChineseVoiceSpeaker(context, settings.externalTtsPackage) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { chineseSpeaker.shutdown() }
    }
    var entryToDelete by remember { mutableStateOf<AudioEntryEntity?>(null) }

    val tabs = listOf("播客广场", "AI 专属", "我的缓存", "录制抓句")
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedCategory by remember { mutableStateOf(PodcastCategory.BEGINNER) }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    // Live RSS feed episodes, error recovery & cancellable request job
    var rssEpisodes by remember { mutableStateOf<List<RssEpisode>>(emptyList()) }
    var loadingRss by remember { mutableStateOf(false) }
    var rssError by remember { mutableStateOf<String?>(null) }
    var activeFeed by remember { mutableStateOf<PodcastFeed?>(null) }
    var fetchJob by remember { mutableStateOf<Job?>(null) }

    var showGlobalSearchDialog by remember { mutableStateOf(false) }
    var globalSearchTerm by remember { mutableStateOf("") }
    var searchingApple by remember { mutableStateOf(false) }
    var appleResults by remember { mutableStateOf<List<PodcastFeed>>(emptyList()) }

    var showAddRssDialog by remember { mutableStateOf(false) }
    var customRssUrl by remember { mutableStateOf("") }
    var feedFetchLimit by remember { mutableIntStateOf(8) }
    val artworkMap = remember { mutableStateMapOf<String, String>() }
    var globalReachable by remember { mutableStateOf(true) }
    // 4-state cache map: key = ep.audioUrl, value = Pair(progressPercentOrNeg1ForIndet, errorMsgOrNull)
    val downloadProgressMap = remember { mutableStateMapOf<String, Float>() }
    val downloadErrorMap = remember { mutableStateMapOf<String, String>() }
    val lifecycleOwner = LocalLifecycleOwner.current

    // 切出去开关梯子回到前台时自动重探，无需重启 App
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    globalReachable = RssPodcastClient.probeGlobalReachable()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(selectedCategory) {
        RssPodcastClient.feedsForCategory(selectedCategory).forEach { feed ->
            if (artworkMap[feed.name].isNullOrBlank()) {
                val cached = RssPodcastClient.cachedArtwork(feed.name)
                if (cached.isNotBlank()) {
                    artworkMap[feed.name] = cached
                } else {
                    launch {
                        val url = RssPodcastClient.lookupArtworkUrl(feed.name)
                        if (url.isNotBlank()) artworkMap[feed.name] = url
                    }
                }
            }
        }
    }

    val collapseFraction by remember {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 1f
            else (listState.firstVisibleItemScrollOffset / 150f).coerceIn(0f, 1f)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    try {
                        val dir = File(context.filesDir, "imports").apply { mkdirs() }
                        val file = File(dir, "local_${System.currentTimeMillis()}.mp3")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(file).use { output -> input.copyTo(output) }
                        }
                        file
                    } catch (_: Exception) { null }
                }
                if (saved != null && saved.exists()) {
                    val entry = AudioEntryEntity(
                        title = "本地导入音频",
                        subtitle = "IMPORT · ${saved.name}",
                        sourceType = "IMPORT",
                        audioPathOrUrl = saved.absolutePath,
                        coverColorInt = 0xFF1F2937.toInt(),
                        durationMs = 60_000L,
                        transcriptJson = "[]"
                    )
                    val id = dao.insertAudioEntry(entry)
                    onShowToast("已导入音频到精听库")
                    onOpenAudioDetail(entry.copy(id = id))
                } else {
                    onShowToast("导入失败")
                }
            }
        }
    }

    fun loadFeed(feed: PodcastFeed, forceRefresh: Boolean = false, limit: Int = 8) {
        fetchJob?.cancel()
        activeFeed = feed
        feedFetchLimit = limit
        rssError = null
        if (limit <= 8 || forceRefresh) rssEpisodes = emptyList()
        loadingRss = true
        fetchJob = scope.launch {
            try {
                val res = RssPodcastClient.fetchEpisodes(
                    feed = feed,
                    limit = limit,
                    forceRefresh = forceRefresh,
                    proxyBase = settings.podcastProxyUrl
                )
                loadingRss = false
                res.fold(
                    onSuccess = { eps ->
                        rssEpisodes = eps
                        rssError = null
                    },
                    onFailure = { err ->
                        rssError = err.message ?: "订阅源暂时不可达"
                    }
                )
            } catch (_: CancellationException) {
                // Superseded by a newer selection
            }
        }
    }

    fun runAppleSearch(term: String) {
        val q = term.trim()
        if (q.isEmpty()) return
        fetchJob?.cancel()
        searchingApple = true
        selectedTab = 0
        scope.launch {
            val res = RssPodcastClient.searchApplePodcasts(q, limit = 12)
            searchingApple = false
            res.fold(
                onSuccess = { feeds ->
                    appleResults = feeds
                    activeFeed = null
                    rssEpisodes = emptyList()
                    rssError = null
                    if (feeds.isEmpty()) onShowToast("未找到匹配的英文播客")
                    else onShowToast("找到 ${feeds.size} 档全球播客")
                },
                onFailure = { err -> onShowToast(err.message ?: "全球检索暂时不可达") }
            )
        }
    }

    val catGlowColor by animateColorAsState(
        targetValue = when (selectedCategory) {
            PodcastCategory.BEGINNER -> Color(0xFF059669)
            PodcastCategory.DAILY -> Color(0xFF2563EB)
            PodcastCategory.NEWS -> Color(0xFF0284C7)
            PodcastCategory.TALK -> Color(0xFF7C3AED)
            PodcastCategory.TECH -> Color(0xFF0D9488)
            PodcastCategory.STORIES -> Color(0xFF3B82F6)
        },
        animationSpec = tween(380),
        label = "cat_glow_color"
    )

    Box(modifier = Modifier.fillMaxSize().background(colors.canvas)) {
        // Dynamic Ambient Color-Bleed Glow smoothly cross-fading per category
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.minDimension <= 1f) return@Canvas
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        catGlowColor.copy(alpha = if (colors.isDark) 0.24f else 0.14f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.16f),
                    radius = size.width * 0.65f
                ),
                radius = size.width * 0.65f,
                center = Offset(size.width * 0.5f, size.height * 0.16f)
            )
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                top = 114.dp,
                bottom = if (playback.audioSource.isNotBlank()) 192.dp else 116.dp
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Fluidly animated Row-1 tab viewport (replaces abrupt conditional swaps!)
            item {
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        val forward = targetState >= initialState
                        (slideInHorizontally(
                            animationSpec = tween(260, easing = FastOutSlowInEasing),
                            initialOffsetX = { w -> if (forward) w / 5 else -w / 5 }
                        ) + fadeIn(tween(220))) togetherWith (slideOutHorizontally(
                            animationSpec = tween(200, easing = FastOutSlowInEasing),
                            targetOffsetX = { w -> if (forward) -w / 7 else w / 7 }
                        ) + fadeOut(tween(150)))
                    },
                    label = "listen_tab_motion"
                ) { tabIdx ->
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (tabIdx == 0) {
                            // Row 2: Category Pills with smooth color animations
                            EdgeFadingLazyRow(contentPadding = PaddingValues(horizontal = 20.dp)) {
                                items(PodcastCategory.entries) { cat ->
                                    val isActive = selectedCategory == cat && appleResults.isEmpty()
                                    val pillBg by animateColorAsState(
                                        targetValue = if (isActive) colors.ink else colors.surfaceSubtle,
                                        animationSpec = tween(220),
                                        label = "cat_bg_${cat.id}"
                                    )
                                    val pillFg by animateColorAsState(
                                        targetValue = if (isActive) colors.canvas else colors.ink,
                                        animationSpec = tween(220),
                                        label = "cat_fg_${cat.id}"
                                    )
                                    Row(
                                        modifier = Modifier
                                            .heightIn(min = 38.dp)
                                            .clip(CircleShape)
                                            .background(pillBg)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                fetchJob?.cancel()
                                                selectedCategory = cat
                                                appleResults = emptyList()
                                                activeFeed = null
                                                rssEpisodes = emptyList()
                                                rssError = null
                                                loadingRss = false
                                            }
                                            .padding(horizontal = 14.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = cat.label,
                                            color = pillFg,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium
                                        )
                                    }
                                }
                                item {
                                    Row(
                                        modifier = Modifier
                                            .heightIn(min = 38.dp)
                                            .clip(CircleShape)
                                            .background(colors.surface)
                                            .border(0.6.dp, colors.cobalt.copy(alpha = 0.35f), CircleShape)
                                            .clickable { showGlobalSearchDialog = true }
                                            .padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.cobalt, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("搜全球播客", color = colors.cobalt, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                                item {
                                    Row(
                                        modifier = Modifier
                                            .heightIn(min = 38.dp)
                                            .clip(CircleShape)
                                            .background(colors.surface)
                                            .clickable { showAddRssDialog = true }
                                            .padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = null, tint = colors.muted, modifier = Modifier.size(14.dp))
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text("粘 RSS", color = colors.muted, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }

                            // 3D Cover-Flow Carousel wrapped in directional AnimatedContent (NO foggy side edge mask!)
                            val carouselKey = Pair(selectedCategory, appleResults.isNotEmpty())
                            AnimatedContent(
                                targetState = carouselKey,
                                transitionSpec = {
                                    val dir = if (targetState.first.ordinal >= initialState.first.ordinal) 1 else -1
                                    (slideInHorizontally(
                                        animationSpec = tween(260, easing = FastOutSlowInEasing),
                                        initialOffsetX = { w -> dir * w / 6 }
                                    ) + scaleIn(initialScale = 0.96f, animationSpec = tween(240)) + fadeIn(tween(220))) togetherWith
                                        (slideOutHorizontally(
                                            animationSpec = tween(200, easing = FastOutSlowInEasing),
                                            targetOffsetX = { w -> -dir * w / 7 }
                                        ) + fadeOut(tween(150)))
                                },
                                label = "cat_carousel_motion"
                            ) { (cat, isSearch) ->
                                val feedsNow = remember(cat, isSearch, appleResults, searchQuery, settings.listeningLevel, globalReachable, settings.podcastProxyUrl, settings.favoriteFeedIds) {
                                    val base = if (isSearch) appleResults else RssPodcastClient.feedsSortedForUser(
                                        category = cat,
                                        listeningLevelId = settings.listeningLevel,
                                        globalReachable = globalReachable,
                                        proxyBase = settings.podcastProxyUrl
                                    )
                                    val q = searchQuery.trim().lowercase()
                                    val filtered = if (q.isEmpty()) base else base.filter { it.name.lowercase().contains(q) || it.level.lowercase().contains(q) }
                                    filtered.sortedByDescending { settings.favoriteFeedIds.contains(it.id) }
                                }
                                val headerText = if (isSearch) "搜索结果 · ${feedsNow.size}" else ""

                                if (searchingApple) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CircularProgressIndicator(color = colors.cobalt, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text("正在检索播客...", color = colors.muted, fontSize = 13.sp)
                                    }
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        if (headerText.isNotEmpty()) {
                                            Text(
                                                text = headerText,
                                                color = colors.subtleInk,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 12.sp,
                                                modifier = Modifier.padding(horizontal = 20.dp)
                                            )
                                        }
                                        LazyRow(
                                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            items(feedsNow, key = { it.id }) { feed ->
                                                val isSelected = activeFeed?.name == feed.name
                                                val idxInRow = feedsNow.indexOf(feed)
                                                val tiltDeg = if (isSelected) 0f else if (idxInRow % 2 == 0) -1.5f else 1.5f
                                                val cardScale by animateFloatAsState(
                                                    targetValue = if (isSelected) 1.04f else 0.94f,
                                                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
                                                    label = "cover_scale_${feed.id}"
                                                )
                                                val cardAlpha by animateFloatAsState(
                                                    targetValue = if (isSelected || activeFeed == null) 1f else 0.84f,
                                                    animationSpec = tween(220),
                                                    label = "cover_alpha_${feed.id}"
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .width(142.dp)
                                                        .height(182.dp)
                                                        .graphicsLayer {
                                                            scaleX = cardScale
                                                            scaleY = cardScale
                                                            rotationZ = tiltDeg
                                                            alpha = cardAlpha
                                                        }
                                                        .clickable { loadFeed(feed) }
                                                ) {
                                                    PodcastEditorialCover(
                                                        feed = feed,
                                                        selected = isSelected,
                                                        artworkUrl = artworkMap[feed.name] ?: feed.artworkUrl,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                    val isFav = settings.favoriteFeedIds.contains(feed.id)
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.TopStart)
                                                            .padding(7.dp)
                                                            .size(26.dp)
                                                            .clip(CircleShape)
                                                            .background(Color.Black.copy(alpha = if (isFav) 0.56f else 0.30f))
                                                            .clickable {
                                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                scope.launch { settingsRepo.toggleFavoriteFeed(feed.id) }
                                                            },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                                            contentDescription = if (isFav) "取消置顶" else "置顶节目",
                                                            tint = if (isFav) Color(0xFFFFD166) else Color.White.copy(alpha = 0.85f),
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                    }
                                                    if (!feed.domesticDirect && !globalReachable && settings.podcastProxyUrl.isBlank()) {
                                                        Text(
                                                            text = "需加速",
                                                            color = Color.White.copy(alpha = 0.92f),
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            modifier = Modifier
                                                                .align(Alignment.TopEnd)
                                                                .padding(8.dp)
                                                                .clip(CircleShape)
                                                                .background(Color.Black.copy(alpha = 0.48f))
                                                                .padding(horizontal = 7.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Smoothly expanding Episodes / Loading / Timeout Recovery Drawer
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp)
                                    .animateContentSize(spring(dampingRatio = 0.82f, stiffness = 360f))
                            ) {
                                val panelState = when {
                                    loadingRss -> 1
                                    rssError != null -> 2
                                    rssEpisodes.isNotEmpty() -> 3
                                    else -> 0
                                }
                                AnimatedContent(
                                    targetState = panelState,
                                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) },
                                    label = "rss_panel_state"
                                ) { st ->
                                    when (st) {
                                        1 -> Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(colors.surface)
                                                .border(0.6.dp, colors.hairline, RoundedCornerShape(18.dp))
                                                .padding(horizontal = 16.dp, vertical = 16.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            CircularProgressIndicator(color = colors.cobalt, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text("正在拉取 ${activeFeed?.name ?: ""}...", color = colors.muted, fontSize = 12.5.sp)
                                        }
                                        2 -> Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(20.dp))
                                                .background(colors.surface)
                                                .border(0.6.dp, colors.hairline, RoundedCornerShape(20.dp))
                                                .padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Text(
                                                text = rssError ?: "订阅源暂时不可达",
                                                color = colors.ink,
                                                fontSize = 13.sp,
                                                lineHeight = 19.sp
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Row(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(42.dp)
                                                        .clip(CircleShape)
                                                        .background(colors.surfaceSubtle)
                                                        .clickable { activeFeed?.let { loadFeed(it, forceRefresh = true) } },
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = colors.ink, modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(5.dp))
                                                    Text("重试拉取", color = colors.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                                }
                                                Row(
                                                    modifier = Modifier
                                                        .weight(1.15f)
                                                        .height(42.dp)
                                                        .clip(CircleShape)
                                                        .background(colors.cobalt)
                                                        .clickable {
                                                            scope.launch { settingsRepo.setPodcastTopic(selectedCategory.label) }
                                                            selectedTab = 1
                                                            onShowToast("已切到 AI 专属 · 离线也能听同题材双人播客")
                                                        },
                                                    horizontalArrangement = Arrangement.Center,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                                    Spacer(modifier = Modifier.width(5.dp))
                                                    Text("AI 生成同题材", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                                }
                                            }
                                        }
                                        3 -> {
                                            val sortedEpisodes = remember(rssEpisodes, settings.playedEpisodeUrls) {
                                                rssEpisodes.sortedBy { settings.playedEpisodeUrls.contains(it.audioUrl) }
                                            }
                                            val allEntries = remember(sortedEpisodes) {
                                                sortedEpisodes.map { ep ->
                                                    AudioEntryEntity(
                                                        title = ep.title,
                                                        subtitle = "${ep.feedName} · ${ep.durationLabel.ifBlank { ep.pubDate }}",
                                                        sourceType = "RSS",
                                                        audioPathOrUrl = ep.audioUrl,
                                                        coverColorInt = 0xFF1F2937.toInt(),
                                                        durationMs = 360_000L,
                                                        transcriptJson = "[]"
                                                    )
                                                }
                                            }
                                            val unplayedCount = remember(sortedEpisodes, settings.playedEpisodeUrls) {
                                                sortedEpisodes.count { !settings.playedEpisodeUrls.contains(it.audioUrl) }
                                            }
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "${activeFeed?.name ?: ""} · 未听 $unplayedCount",
                                                        color = colors.subtleInk,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 11.5.sp
                                                    )
                                                    Row(
                                                        modifier = Modifier
                                                            .clip(CircleShape)
                                                            .background(colors.cobalt)
                                                            .clickable {
                                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                val queue = allEntries.filter { !settings.playedEpisodeUrls.contains(it.audioPathOrUrl) }
                                                                    .ifEmpty { allEntries }
                                                                EchoPlaybackService.loadQueueAndPlay(context, queue, 0, settings.ttsSpeed)
                                                                onShowToast("已开启连播队列（共 ${queue.size} 期）")
                                                            }
                                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                                        Spacer(modifier = Modifier.width(3.dp))
                                                        Text("连播未听", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                                    }
                                                }
                                                InsetGroupedSection {
                                                    sortedEpisodes.forEachIndexed { idx, ep ->
                                                        val remoteEntry = allEntries[idx]
                                                        val isPlayed = settings.playedEpisodeUrls.contains(ep.audioUrl)
                                                        val isEpPlaying = playback.audioSource == ep.audioUrl && playback.isPlaying
                                                        val isEpLoading = playback.audioSource == ep.audioUrl && playback.isLoading
                                                        val epPlayInteraction = remember(ep.audioUrl) { MutableInteractionSource() }
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 10.dp, vertical = 10.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(40.dp)
                                                                    .pressScale(epPlayInteraction, 0.88f)
                                                                    .clip(CircleShape)
                                                                    .background(if (isEpPlaying || isEpLoading) colors.cobalt.copy(alpha = 0.14f) else Color.Transparent)
                                                                    .clickable(
                                                                        interactionSource = epPlayInteraction,
                                                                        indication = null
                                                                    ) {
                                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                        if (playback.audioSource == ep.audioUrl && !isEpLoading) {
                                                                            EchoPlaybackService.togglePlayPause(context)
                                                                        } else if (!isEpLoading) {
                                                                            EchoPlaybackService.loadQueueAndPlay(context, allEntries, idx, settings.ttsSpeed)
                                                                            onShowToast("缓冲播放：${ep.title.take(18)}")
                                                                        }
                                                                    },
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                if (isEpLoading) {
                                                                    CircularProgressIndicator(
                                                                        color = colors.cobalt,
                                                                        strokeWidth = 2.dp,
                                                                        modifier = Modifier.size(18.dp)
                                                                    )
                                                                } else {
                                                                    Icon(
                                                                        imageVector = if (isEpPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                                                        contentDescription = if (isEpPlaying) "暂停" else "播放",
                                                                        tint = if (isEpPlaying) colors.cobalt else if (isPlayed) colors.subtleInk else colors.ink,
                                                                        modifier = Modifier.size(22.dp)
                                                                    )
                                                                }
                                                            }
                                                            Spacer(modifier = Modifier.width(8.dp))
                                                            Column(
                                                                modifier = Modifier
                                                                    .weight(1f)
                                                                    .clickable {
                                                                        EchoPlaybackService.setPendingQueue(allEntries)
                                                                        onOpenAudioDetail(remoteEntry)
                                                                    }
                                                                    .padding(vertical = 3.dp)
                                                            ) {
                                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                                    if (isPlayed) {
                                                                        Icon(Icons.Rounded.CheckCircle, contentDescription = "已听", tint = colors.subtleInk, modifier = Modifier.size(13.dp))
                                                                    }
                                                                    Text(
                                                                        text = ep.title,
                                                                        color = if (isPlayed) colors.subtleInk else colors.ink,
                                                                        fontSize = 14.sp,
                                                                        fontWeight = FontWeight.Medium,
                                                                        maxLines = 1
                                                                    )
                                                                }
                                                                val savedPos = PlaybackPositionStore.get(settings.episodePositionsJson, ep.audioUrl)
                                                                val resumePrefix = if (!isPlayed && savedPos >= 10_000L) "续播 ${PlaybackPositionStore.formatTimestamp(savedPos)} · " else ""
                                                                Text(resumePrefix + ep.description.ifBlank { ep.pubDate }, color = colors.muted, fontSize = 12.sp, maxLines = 1)
                                                            }
                                                            // 4 态缓存图标：未缓存云朵 / 下载中百分比进度环 / 已缓存实心勾 / 失败重试
                                                            val cachedLocalEntry = audioEntries.firstOrNull { saved ->
                                                                saved.sourceType == "RSS" &&
                                                                    saved.audioPathOrUrl.startsWith("/") &&
                                                                    saved.title == ep.title
                                                            }
                                                            val dlProg = downloadProgressMap[ep.audioUrl]
                                                            val dlErr = downloadErrorMap[ep.audioUrl]
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(44.dp)
                                                                    .clip(CircleShape)
                                                                    .clickable(enabled = dlProg == null) {
                                                                        if (cachedLocalEntry != null) {
                                                                            onOpenAudioDetail(cachedLocalEntry)
                                                                            return@clickable
                                                                        }
                                                                        downloadErrorMap.remove(ep.audioUrl)
                                                                        downloadProgressMap[ep.audioUrl] = -1f
                                                                        scope.launch {
                                                                            val dest = File(context.filesDir, "podcasts/rss_${System.currentTimeMillis()}.mp3")
                                                                            val dlRes = RssPodcastClient.downloadAudio(
                                                                                url = ep.audioUrl,
                                                                                destFile = dest,
                                                                                proxyBase = settings.podcastProxyUrl,
                                                                                onProgress = { written, total ->
                                                                                    val frac = if (total > 0L) (written.toFloat() / total.toFloat()).coerceIn(0.01f, 1f) else -1f
                                                                                    downloadProgressMap[ep.audioUrl] = frac
                                                                                }
                                                                            )
                                                                            downloadProgressMap.remove(ep.audioUrl)
                                                                            dlRes.fold(
                                                                                onSuccess = { file ->
                                                                                    dao.insertAudioEntry(
                                                                                        AudioEntryEntity(
                                                                                            title = ep.title,
                                                                                            subtitle = "${ep.feedName} · 已离线",
                                                                                            sourceType = "RSS",
                                                                                            audioPathOrUrl = file.absolutePath,
                                                                                            coverColorInt = 0xFF1F2937.toInt(),
                                                                                            durationMs = 360_000L,
                                                                                            transcriptJson = "[]"
                                                                                        )
                                                                                    )
                                                                                    onShowToast("已离线缓存，点开可生成精准双语")
                                                                                },
                                                                                onFailure = { err ->
                                                                                    downloadErrorMap[ep.audioUrl] = err.message ?: "缓存失败"
                                                                                    onShowToast(err.message ?: "缓存失败")
                                                                                }
                                                                            )
                                                                        }
                                                                    },
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                when {
                                                                    cachedLocalEntry != null -> {
                                                                        Icon(
                                                                            imageVector = Icons.Rounded.CheckCircle,
                                                                            contentDescription = "已缓存",
                                                                            tint = Color(0xFF059669),
                                                                            modifier = Modifier.size(21.dp)
                                                                        )
                                                                    }
                                                                    dlProg != null && dlProg >= 0f -> {
                                                                        CircularProgressIndicator(
                                                                            progress = { dlProg },
                                                                            color = colors.cobalt,
                                                                            trackColor = colors.surfaceSubtle,
                                                                            strokeWidth = 2.4.dp,
                                                                            modifier = Modifier.size(28.dp)
                                                                        )
                                                                        Text(
                                                                            text = "${(dlProg * 100).toInt()}",
                                                                            color = colors.cobalt,
                                                                            fontFamily = FontFamily.Monospace,
                                                                            fontSize = 8.5.sp,
                                                                            fontWeight = FontWeight.Bold
                                                                        )
                                                                    }
                                                                    dlProg != null -> {
                                                                        CircularProgressIndicator(
                                                                            color = colors.cobalt,
                                                                            strokeWidth = 2.2.dp,
                                                                            modifier = Modifier.size(22.dp)
                                                                        )
                                                                    }
                                                                    dlErr != null -> {
                                                                        Icon(
                                                                            imageVector = Icons.Rounded.Refresh,
                                                                            contentDescription = "重试缓存",
                                                                            tint = colors.danger,
                                                                            modifier = Modifier.size(20.dp)
                                                                        )
                                                                    }
                                                                    else -> {
                                                                        Icon(
                                                                            imageVector = Icons.Rounded.CloudDownload,
                                                                            contentDescription = "缓存",
                                                                            tint = colors.cobalt,
                                                                            modifier = Modifier.size(20.dp)
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        if (idx < sortedEpisodes.lastIndex) InsetDivider(indentStart = 58.dp)
                                                    }
                                                }
                                                if (feedFetchLimit < 30 && activeFeed != null) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(40.dp)
                                                            .clip(CircleShape)
                                                            .background(colors.surface)
                                                            .border(0.5.dp, colors.hairline, CircleShape)
                                                            .clickable { activeFeed?.let { loadFeed(it, limit = 30) } },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text("加载更多往期单集", color = colors.muted, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                                    }
                                                }
                                            }
                                        }
                                        else -> Unit
                                    }
                                }
                            }
                        } else if (tabIdx == 1) {
                            val styles = listOf("日常闲聊", "新闻简报", "脱口秀互怼", "科技圆桌")
                            EdgeFadingLazyRow(contentPadding = PaddingValues(horizontal = 20.dp)) {
                                items(styles) { style ->
                                    val active = settings.podcastTopic == style
                                    val bg by animateColorAsState(if (active) colors.ink else colors.surfaceSubtle, tween(200), label = "ai_bg_$style")
                                    val fg by animateColorAsState(if (active) colors.canvas else colors.ink, tween(200), label = "ai_fg_$style")
                                    Box(
                                        modifier = Modifier
                                            .heightIn(min = 38.dp)
                                            .clip(CircleShape)
                                            .background(bg)
                                            .clickable {
                                                scope.launch { settingsRepo.setPodcastTopic(style) }
                                                onShowToast("已设为「$style」")
                                            }
                                            .padding(horizontal = 14.dp, vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(style, color = fg, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }

                        // Saved library filtered smoothly for the current tab
                        val filteredLibrary = remember(audioEntries, tabIdx, searchQuery) {
                            audioEntries.filter { entry ->
                                val tabOk = when (tabIdx) {
                                    1 -> entry.sourceType == "AI_PODCAST"
                                    2 -> entry.sourceType == "RSS"
                                    3 -> entry.sourceType == "RECORDING" || entry.sourceType == "IMPORT"
                                    else -> true
                                }
                                val q = searchQuery.trim().lowercase()
                                val queryOk = q.isEmpty() || entry.title.lowercase().contains(q) || entry.subtitle.lowercase().contains(q)
                                tabOk && queryOk
                            }
                        }

                        // 收拢为一行双胶囊工具条，释放首屏空间避免压到底部导航栏
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(CircleShape)
                                    .background(colors.surface)
                                    .border(0.5.dp, colors.hairline, CircleShape)
                                    .clickable { onOpenLiveCaption() }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(if (isLiveCaptionRunning) colors.danger else colors.cobalt))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isLiveCaptionRunning) "字幕录制中" else "实时字幕",
                                    color = colors.ink,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(CircleShape)
                                    .background(colors.surface)
                                    .border(0.5.dp, colors.hairline, CircleShape)
                                    .clickable { importLauncher.launch("audio/*") }
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = colors.muted, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(7.dp))
                                Text("导入本地音频", color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            }
                        }

                        Box(modifier = Modifier.padding(horizontal = 20.dp)) {
                            if (filteredLibrary.isEmpty()) {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                                    Text("暂无内容，去「播客广场」下载或导入音频吧", color = colors.muted, fontSize = 13.sp)
                                }
                            } else {
                                InsetGroupedSection(header = "本地与已存 · ${filteredLibrary.size}") {
                                    filteredLibrary.forEachIndexed { idx, entry ->
                                        val isMediaFile = entry.audioPathOrUrl.startsWith("/") || entry.audioPathOrUrl.startsWith("http")
                                        val isEntryPlaying = if (isMediaFile) {
                                            playback.audioSource == entry.audioPathOrUrl && playback.isPlaying
                                        } else {
                                            isTtsSpeaking && ttsPlayingId == "lib_${entry.id}"
                                        }
                                        val isEntryLoading = isMediaFile && playback.audioSource == entry.audioPathOrUrl && playback.isLoading
                                        val libPlayInteraction = remember(entry.id) { MutableInteractionSource() }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            // 独立播放/暂停三角按钮：轻点就地播放，带按压回弹与缓冲转圈反馈
                                            Box(
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .pressScale(libPlayInteraction, 0.88f)
                                                    .clip(RoundedCornerShape(11.dp))
                                                    .background(if (isEntryPlaying || isEntryLoading) colors.cobalt.copy(alpha = 0.14f) else colors.surfaceSubtle)
                                                    .clickable(
                                                        interactionSource = libPlayInteraction,
                                                        indication = null
                                                    ) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        if (isMediaFile) {
                                                            if (playback.audioSource == entry.audioPathOrUrl && !isEntryLoading) {
                                                                EchoPlaybackService.togglePlayPause(context)
                                                            } else if (!isEntryLoading) {
                                                                tts.stop()
                                                                val queue = filteredLibrary.filter { it.audioPathOrUrl.startsWith("/") || it.audioPathOrUrl.startsWith("http") }
                                                                val startIdx = queue.indexOfFirst { it.audioPathOrUrl == entry.audioPathOrUrl }.coerceAtLeast(0)
                                                                EchoPlaybackService.loadQueueAndPlay(context, queue.ifEmpty { listOf(entry) }, startIdx, settings.ttsSpeed)
                                                            }
                                                        } else {
                                                            if (isEntryPlaying) {
                                                                tts.stop()
                                                            } else {
                                                                val pairs = try {
                                                                    kotlinx.serialization.json.Json.parseToJsonElement(entry.transcriptJson)
                                                                        .let { el -> (el as? kotlinx.serialization.json.JsonArray)?.mapNotNull { item ->
                                                                            val obj = item as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                                                                            val en = (obj["en"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
                                                                            val zh = (obj["zh"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                                                                            en to zh
                                                                        } }.orEmpty()
                                                                } catch (_: Exception) { emptyList() }
                                                                if (pairs.isNotEmpty()) {
                                                                    EchoPlaybackService.pauseForShadowing()
                                                                    if (settings.bilingualCompanion && pairs.any { it.second.isNotBlank() }) {
                                                                        tts.speakBilingualQueue(
                                                                            pairs = pairs,
                                                                            rateOverride = settings.ttsSpeed,
                                                                            playingId = "lib_${entry.id}",
                                                                            speakerIdOverride = settings.voiceId,
                                                                            onSpeakChinese = { zh -> chineseSpeaker.speakChineseUnified(zh, settings, tts) }
                                                                        )
                                                                    } else {
                                                                        tts.speakQueue(pairs.map { it.first }, settings.ttsSpeed, playingId = "lib_${entry.id}", speakerIdOverride = settings.voiceId)
                                                                    }
                                                                } else {
                                                                    onShowToast("该条目暂无可播文稿")
                                                                }
                                                            }
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (isEntryLoading) {
                                                    CircularProgressIndicator(
                                                        color = colors.cobalt,
                                                        strokeWidth = 2.dp,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = if (isEntryPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                                        contentDescription = if (isEntryPlaying) "暂停" else "直接播放",
                                                        tint = if (isEntryPlaying) colors.cobalt else colors.ink,
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(12.dp))
                                            // 其余区域：轻点跳详情，长按弹出删除确认
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .combinedClickable(
                                                        onClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            onOpenAudioDetail(entry)
                                                        },
                                                        onLongClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            entryToDelete = entry
                                                        }
                                                    )
                                                    .padding(vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(entry.title, color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    val displaySubtitle = if (entry.subtitle.contains("阶段三") || entry.subtitle.contains("占位")) {
                                                        "Echo FM · 示例"
                                                    } else {
                                                        entry.subtitle
                                                    }
                                                    Text(displaySubtitle, color = colors.muted, fontSize = 12.sp, maxLines = 1)
                                                }
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = String.format("%02d:%02d", (entry.durationMs / 60000), (entry.durationMs / 1000) % 60),
                                                    color = colors.subtleInk,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                        if (idx < filteredLibrary.lastIndex) InsetDivider(indentStart = 70.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.canvas.copy(alpha = 0.96f))
        ) {
            CollapsingLargeTopBar(
                title = "随身听",
                subtitle = "",
                collapseFraction = collapseFraction,
                actions = {
                    MorphingSearchPill(
                        expanded = searchExpanded,
                        query = searchQuery,
                        placeholder = "筛选播客或抓句...",
                        onExpandedChange = { searchExpanded = it },
                        onQueryChange = { searchQuery = it }
                    )
                }
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                ElasticUnderlineTabs(tabs = tabs, selectedIndex = selectedTab, onSelect = { selectedTab = it })
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline.copy(alpha = if (collapseFraction > 0.05f) 1f else 0.35f))
        }
    }

    entryToDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { entryToDelete = null },
            containerColor = colors.surface,
            titleContentColor = colors.ink,
            textContentColor = colors.muted,
            title = { Text("删除这条音频？", fontWeight = FontWeight.SemiBold) },
            text = { Text("将移除「${entry.title}」及本地缓存文件") },
            confirmButton = {
                TextButton(onClick = {
                    entryToDelete = null
                    scope.launch {
                        if (playback.audioSource == entry.audioPathOrUrl) {
                            EchoPlaybackService.stopPlayback(context)
                        }
                        if (ttsPlayingId == "lib_${entry.id}") {
                            tts.stop()
                        }
                        val localPath = entry.audioPathOrUrl
                        if (localPath.startsWith(context.filesDir.absolutePath)) {
                            runCatching { File(localPath).delete() }
                        }
                        dao.deleteAudioEntry(entry)
                        onShowToast("已删除音频")
                    }
                }) {
                    Text("删除", color = colors.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { entryToDelete = null }) {
                    Text("取消", color = colors.muted)
                }
            }
        )
    }

    if (showGlobalSearchDialog) {
        AlertDialog(
            onDismissRequest = { showGlobalSearchDialog = false },
            containerColor = colors.surface,
            title = { Text("搜索全球免费英文播客", color = colors.ink, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = globalSearchTerm,
                    onValueChange = { globalSearchTerm = it },
                    label = { Text("输入节目名或关键词（如 comedy / BBC / AI）") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showGlobalSearchDialog = false
                    runAppleSearch(globalSearchTerm)
                }) {
                    Text("搜索", color = colors.cobalt, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showGlobalSearchDialog = false }) { Text("取消", color = colors.muted) }
            }
        )
    }

    if (showAddRssDialog) {
        AlertDialog(
            onDismissRequest = { showAddRssDialog = false },
            containerColor = colors.surface,
            title = { Text("添加自定义 RSS 播客", color = colors.ink, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = customRssUrl,
                    onValueChange = { customRssUrl = it },
                    label = { Text("RSS Feed URL") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val url = customRssUrl.trim()
                    showAddRssDialog = false
                    if (url.startsWith("http")) {
                        selectedTab = 0
                        loadFeed(PodcastFeed("custom", "自定义播客", "自选", "原声", url))
                    } else onShowToast("请输入有效的 http/https 链接")
                }) {
                    Text("拉取", color = colors.cobalt, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddRssDialog = false }) { Text("取消", color = colors.muted) }
            }
        )
    }
}
