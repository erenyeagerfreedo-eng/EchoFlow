package com.echoflow.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.local.DailyActivityEntity
import com.echoflow.app.data.local.EchoDao
import com.echoflow.app.data.local.PhotoSnapEntity
import com.echoflow.app.data.local.VocabCardEntity
import com.echoflow.app.data.remote.AiApiClient
import com.echoflow.app.data.remote.DemoData
import com.echoflow.app.data.remote.ImageCompressor
import com.echoflow.app.data.remote.ParsedPhotoResult
import com.echoflow.app.data.remote.SavedCompressedImage
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.ui.components.pressScale
import com.echoflow.app.ui.theme.EchoTheme
import com.echoflow.app.widget.MascotWidget
import com.echoflow.app.widget.PolaroidWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoSnapScreen(
    settings: AppSettings,
    snaps: List<PhotoSnapEntity>,
    dao: EchoDao,
    apiClient: AiApiClient,
    tts: TtsSpeaker,
    onSnapOpened: (Long) -> Unit,
    onPracticeWithPhoto: (String) -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val colors = EchoTheme.colors

    var modeIndex by remember { mutableIntStateOf(0) } // 0 = 拍摄, 1 = 图鉴
    var isAnalyzing by remember { mutableStateOf(false) }

    // 拍完后原地停留：直接在原图上播放扫描光带 + 弹出气泡
    var activeCaptureFile by remember { mutableStateOf<File?>(null) }
    var activeSnap by remember { mutableStateOf<PhotoSnapEntity?>(null) }
    var snapToDelete by remember { mutableStateOf<PhotoSnapEntity?>(null) }

    val observedActiveCards by remember(activeSnap?.id) {
        activeSnap?.id?.let { dao.observeVocabForPhoto(it) } ?: flowOf(emptyList())
    }.collectAsState(initial = emptyList())

    fun resetToCamera() {
        activeCaptureFile = null
        activeSnap = null
        isAnalyzing = false
        tts.stop()
    }

    BackHandler(enabled = modeIndex == 0 && activeCaptureFile != null) {
        resetToCamera()
    }

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCameraPerm = granted
    }

    val imageCapture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var currentZoom by remember { mutableFloatStateOf(1f) }
    var minZoom by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(4f) }

    suspend fun saveSnapInPlace(compressed: SavedCompressedImage, result: ParsedPhotoResult) {
        val snapEntity = PhotoSnapEntity(
            imagePath = compressed.file.absolutePath,
            dominantColorInt = compressed.dominantColorInt,
            sceneSummaryEn = result.sceneSummaryEn,
            sceneSummaryZh = result.sceneSummaryZh
        )
        val snapId = dao.insertPhotoSnap(snapEntity)
        val cards = result.items.map { item ->
            VocabCardEntity(
                sourceType = "PHOTO",
                photoSnapId = snapId,
                word = item.word,
                ipa = item.ipa,
                zhMeaning = item.zhMeaning,
                exampleEn = item.exampleEn,
                exampleZh = item.exampleZh,
                bboxYmin = item.bboxYmin,
                bboxXmin = item.bboxXmin,
                bboxYmax = item.bboxYmax,
                bboxXmax = item.bboxXmax,
                isStarred = true
            )
        }
        dao.insertVocabCards(cards)
        val todayKey = LocalDate.now().toString()
        val prev = dao.getActivityForDate(todayKey) ?: DailyActivityEntity(todayKey)
        dao.upsertActivity(prev.copy(photoCount = prev.photoCount + 1))

        activeSnap = snapEntity.copy(id = snapId)
        isAnalyzing = false

        if (settings.autoReadPhotoWords && cards.isNotEmpty()) {
            tts.speakQueue(cards.map { it.word }, settings.ttsSpeed, speakerIdOverride = settings.voiceId)
        }

        try {
            PolaroidWidget().updateAll(context)
            MascotWidget().updateAll(context)
        } catch (_: Exception) {}
    }

    fun analyzeCompressedImage(compressed: SavedCompressedImage) {
        activeCaptureFile = compressed.file
        activeSnap = null
        isAnalyzing = true
        scope.launch {
            val apiResult = apiClient.analyzePhoto(settings, compressed.jpegBytes)
            apiResult.fold(
                onSuccess = { parsed -> saveSnapInPlace(compressed, parsed) },
                onFailure = { err ->
                    compressed.file.delete()
                    activeCaptureFile = null
                    activeSnap = null
                    isAnalyzing = false
                    onShowToast(err.message ?: "识别失败，请稍后重试")
                }
            )
        }
    }

    fun runDemoDesk() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            val compressed = withContext(Dispatchers.IO) {
                ImageCompressor.generateDemoDeskSnap(context)
            }
            activeCaptureFile = compressed.file
            activeSnap = null
            isAnalyzing = true
            saveSnapInPlace(compressed, DemoData.deskDemoResult)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val compressed = try {
                    withContext(Dispatchers.IO) {
                        ImageCompressor.compressAndSaveFromUri(context, uri)
                    }
                } catch (e: Exception) {
                    onShowToast(e.message ?: "读取图片失败")
                    return@launch
                }
                analyzeCompressedImage(compressed)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(if (modeIndex == 0) Color(0xFF0B0B0D) else colors.canvas)) {
        val currentCapture = activeCaptureFile
        if (modeIndex == 0 && currentCapture != null) {
            PhotoInteractiveOverlay(
                imageFile = currentCapture,
                cards = observedActiveCards,
                isAnalyzing = isAnalyzing,
                settings = settings,
                tts = tts,
                dao = dao,
                topLeftLabel = "重拍",
                bottomPadding = 96.dp,
                onTopLeftAction = { resetToCamera() },
                onPracticeWithPhoto = onPracticeWithPhoto,
                sceneSummaryEn = activeSnap?.sceneSummaryEn.orEmpty()
            )
        } else {
            AnimatedContent(
                targetState = modeIndex,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "photo_mode"
            ) { mode ->
                if (mode == 0) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (hasCameraPerm) {
                            AndroidView(
                                factory = { ctx ->
                                    PreviewView(ctx).apply {
                                        scaleType = PreviewView.ScaleType.FILL_CENTER
                                        val future = ProcessCameraProvider.getInstance(ctx)
                                        future.addListener({
                                            val provider = future.get()
                                            val preview = Preview.Builder().build().also {
                                                it.surfaceProvider = surfaceProvider
                                            }
                                            try {
                                                provider.unbindAll()
                                                val cam = provider.bindToLifecycle(
                                                    lifecycleOwner,
                                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                                    preview,
                                                    imageCapture
                                                )
                                                boundCamera = cam
                                                cam.cameraInfo.zoomState.value?.let { zs ->
                                                    minZoom = zs.minZoomRatio
                                                    maxZoom = zs.maxZoomRatio
                                                    currentZoom = zs.zoomRatio
                                                }
                                                cam.cameraInfo.zoomState.observe(lifecycleOwner) { zs ->
                                                    if (zs != null) {
                                                        minZoom = zs.minZoomRatio
                                                        maxZoom = zs.maxZoomRatio
                                                        currentZoom = zs.zoomRatio
                                                    }
                                                }
                                            } catch (_: Exception) {}
                                        }, ContextCompat.getMainExecutor(ctx))
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(boundCamera) {
                                        detectTransformGestures { _, _, zoomChange, _ ->
                                            val cam = boundCamera ?: return@detectTransformGestures
                                            val target = (currentZoom * zoomChange).coerceIn(minZoom, maxZoom)
                                            cam.cameraControl.setZoomRatio(target)
                                        }
                                    }
                            )
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.align(Alignment.Center).padding(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CameraAlt,
                                    contentDescription = null,
                                    tint = Color(0xFFF5F3EE).copy(alpha = 0.7f),
                                    modifier = Modifier.size(40.dp)
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Text("开启相机权限即可实景识物", color = Color(0xFFF5F3EE), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                Spacer(modifier = Modifier.height(16.dp))
                                Box(
                                    modifier = Modifier
                                        .size(width = 128.dp, height = 44.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF2F6BFF))
                                        .clickable { permLauncher.launch(Manifest.permission.CAMERA) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "允许相机",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(220.dp)
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.76f))
                                    )
                                )
                        )

                        if (!settings.hasVisionKey()) {
                            Text(
                                text = "未填 Key · 可点「示例图」",
                                color = Color.White.copy(alpha = 0.92f),
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 68.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }

                        // 快捷变焦倍率胶囊（根据硬件真实支持范围显示）
                        if (hasCameraPerm && maxZoom > 1.1f) {
                            val presets = remember(minZoom, maxZoom) {
                                listOf(0.5f, 1f, 2f, 3f).filter { it in (minZoom - 0.05f)..(maxZoom + 0.05f) }
                                    .ifEmpty { listOf(1f) }
                            }
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 198.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xA60F121C))
                                    .border(0.6.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                presets.forEach { z ->
                                    val isCur = kotlin.math.abs(currentZoom - z) < 0.25f ||
                                        (z == presets.minOrNull() && currentZoom < z) ||
                                        (z == presets.maxOrNull() && currentZoom > z)
                                    val label = if (z % 1f == 0f) "${z.toInt()}×" else "${z}×"
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (isCur) Color.White else Color.Transparent)
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                boundCamera?.cameraControl?.setZoomRatio(z.coerceIn(minZoom, maxZoom))
                                            }
                                            .padding(horizontal = 11.dp, vertical = 5.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (isCur) Color(0xFF111318) else Color.White.copy(alpha = 0.88f),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(bottom = 110.dp, start = 28.dp, end = 28.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        galleryLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                    .padding(12.dp)
                            ) {
                                Icon(Icons.Rounded.PhotoLibrary, contentDescription = "相册", tint = Color.White, modifier = Modifier.size(24.dp))
                                Spacer(modifier = Modifier.height(3.dp))
                                Text("相册", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
                            }

                            val shutterInteraction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .size(74.dp)
                                    .pressScale(shutterInteraction, 0.91f)
                                    .clip(CircleShape)
                                    .border(3.dp, Color.White, CircleShape)
                                    .padding(5.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .clickable(
                                        interactionSource = shutterInteraction,
                                        indication = null
                                    ) {
                                        if (!hasCameraPerm) {
                                            permLauncher.launch(Manifest.permission.CAMERA)
                                            return@clickable
                                        }
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val tempFile = File(context.cacheDir, "cam_${System.currentTimeMillis()}.jpg")
                                        val output = ImageCapture.OutputFileOptions.Builder(tempFile).build()
                                        imageCapture.takePicture(
                                            output,
                                            ContextCompat.getMainExecutor(context),
                                            object : ImageCapture.OnImageSavedCallback {
                                                override fun onImageSaved(res: ImageCapture.OutputFileResults) {
                                                    scope.launch {
                                                        val compressed = withContext(Dispatchers.IO) {
                                                            ImageCompressor.compressAndSaveFromFile(context, tempFile).also {
                                                                tempFile.delete()
                                                            }
                                                        }
                                                        analyzeCompressedImage(compressed)
                                                    }
                                                }
                                                override fun onError(exc: ImageCaptureException) {
                                                    onShowToast("拍照失败：${exc.message}")
                                                }
                                            }
                                        )
                                    }
                            )

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { runDemoDesk() }
                                    .padding(12.dp)
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = "示例图", tint = Color(0xFF93C5FD), modifier = Modifier.size(24.dp))
                                Spacer(modifier = Modifier.height(3.dp))
                                Text("示例图", color = Color(0xFF93C5FD), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(colors.canvas)
                            .padding(top = 68.dp)
                    ) {
                        if (snaps.isEmpty()) {
                            Box(modifier = Modifier.fillMaxSize().padding(bottom = 120.dp), contentAlignment = Alignment.Center) {
                                Text("还没有拍立得记录", color = colors.muted, fontSize = 14.sp)
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 118.dp, top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(snaps, key = { it.id }) { snap ->
                                    val dateStr = remember(snap.createdAt) {
                                        SimpleDateFormat("MMM dd", Locale.US).format(Date(snap.createdAt)).uppercase(Locale.US)
                                    }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(colors.surface)
                                            .border(0.5.dp, colors.hairline, RoundedCornerShape(16.dp))
                                            .combinedClickable(
                                                onClick = { onSnapOpened(snap.id) },
                                                onLongClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    snapToDelete = snap
                                                }
                                            )
                                            .padding(8.dp)
                                    ) {
                                        AsyncImage(
                                            model = File(snap.imagePath),
                                            contentDescription = snap.sceneSummaryEn,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = snap.sceneSummaryEn,
                                            color = colors.ink,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "$dateStr · ${snap.sceneSummaryZh}",
                                            color = colors.subtleInk,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 顶部极简「拍摄 / 图鉴」切换胶囊（拍完查看原图叠加时隐藏）
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp)
                    .clip(CircleShape)
                    .background(if (modeIndex == 0) Color.Black.copy(alpha = 0.48f) else colors.surfaceSubtle)
                    .border(0.5.dp, Color.White.copy(alpha = if (modeIndex == 0) 0.22f else 0f), CircleShape)
                    .padding(3.dp)
            ) {
                listOf("拍摄", "图鉴 (${snaps.size})").forEachIndexed { idx, label ->
                    val selected = modeIndex == idx
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                when {
                                    selected && modeIndex == 0 -> Color.White.copy(alpha = 0.92f)
                                    selected -> colors.surface
                                    else -> Color.Transparent
                                }
                            )
                            .clickable { modeIndex = idx }
                            .padding(horizontal = 18.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = label,
                            color = when {
                                selected && modeIndex == 0 -> Color(0xFF141413)
                                selected -> colors.ink
                                modeIndex == 0 -> Color.White.copy(alpha = 0.85f)
                                else -> colors.muted
                            },
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }

    snapToDelete?.let { snap ->
        AlertDialog(
            onDismissRequest = { snapToDelete = null },
            containerColor = colors.surface,
            titleContentColor = colors.ink,
            textContentColor = colors.muted,
            title = { Text("删除这张图鉴照片？", fontWeight = FontWeight.SemiBold) },
            text = { Text("将移除「${snap.sceneSummaryEn}」") },
            confirmButton = {
                TextButton(onClick = {
                    snapToDelete = null
                    scope.launch {
                        runCatching { File(snap.imagePath).delete() }
                        dao.deletePhotoSnap(snap)
                        onShowToast("已删除图鉴照片")
                    }
                }) {
                    Text("删除", color = colors.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { snapToDelete = null }) {
                    Text("取消", color = colors.muted)
                }
            }
        )
    }
}
