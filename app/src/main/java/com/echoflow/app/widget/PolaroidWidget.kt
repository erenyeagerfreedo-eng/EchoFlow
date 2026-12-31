package com.echoflow.app.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.echoflow.app.MainActivity
import com.echoflow.app.data.local.EchoDatabase
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

class PolaroidWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val dao = EchoDatabase.getInstance(context).echoDao()
        val now = System.currentTimeMillis()
        val dayMs = 24L * 60L * 60L * 1000L
        val allPhotoVocab = dao.getAllPhotoVocabOnce(60)
        // 优先轮播 1~7 天内或已到期需要回顾的拍立得生词，每 4 小时自动切换一张
        val reviewCandidates = allPhotoVocab.filter { card ->
            card.nextReviewAt <= now || (now - card.createdAt) in dayMs..(7L * dayMs)
        }.ifEmpty { allPhotoVocab }
        val slot = (now / (4L * 60L * 60L * 1000L)).toInt()
        val pickedCard = if (reviewCandidates.isNotEmpty()) {
            reviewCandidates[kotlin.math.abs(slot) % reviewCandidates.size]
        } else null
        val snap = pickedCard?.photoSnapId?.let { dao.getPhotoSnapById(it) } ?: dao.getLatestPhotoSnap()
        val topCard = pickedCard ?: snap?.let { dao.getVocabForPhoto(it.id).firstOrNull() }
        val thumbBitmap = snap?.imagePath?.let { loadDownsampledBitmap(it, 340) }
        val isReviewThrowback = snap != null && (now - snap.createdAt) >= dayMs
        val rawDate = snap?.createdAt?.let {
            SimpleDateFormat("MMM dd", Locale.US).format(Date(it)).uppercase(Locale.US)
        } ?: "POLAROID"
        val dateStr = if (isReviewThrowback) "回顾 · $rawDate" else rawDate

        provideContent {
            PolaroidWidgetContent(
                context = context,
                bitmap = thumbBitmap,
                dateStr = dateStr,
                word = topCard?.word ?: "Snap a moment",
                zhMeaning = topCard?.zhMeaning ?: "拍一张日常照片，做成你的英文拍立得",
                exampleEn = topCard?.exampleEn ?: snap?.sceneSummaryEn ?: "Turn everyday life into natural English.",
                hasSnap = snap != null
            )
        }
    }

    private fun loadDownsampledBitmap(path: String, maxDim: Int): Bitmap? {
        val file = File(path)
        if (!file.exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        var sample = 1
        while (max(opts.outWidth / sample, opts.outHeight / sample) > maxDim * 2) {
            sample *= 2
        }
        val decode = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val longest = max(decode.width, decode.height)
        return if (longest > maxDim) {
            val ratio = maxDim.toFloat() / longest
            Bitmap.createScaledBitmap(
                decode,
                (decode.width * ratio).toInt().coerceAtLeast(1),
                (decode.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            decode
        }
    }
}

@Composable
private fun PolaroidWidgetContent(
    context: Context,
    bitmap: Bitmap?,
    dateStr: String,
    word: String,
    zhMeaning: String,
    exampleEn: String,
    hasSnap: Boolean
) {
    val frameBg = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF121216))
    val ink = ColorProvider(day = Color(0xFF09090B), night = Color(0xFFF5F5F7))
    val muted = ColorProvider(day = Color(0xFF686870), night = Color(0xFF8E8E98))
    val pillBg = ColorProvider(day = Color(0xFFE9EBF2), night = Color(0xFF1D2433))
    val accentInk = ColorProvider(day = Color(0xFF2F6BFF), night = Color(0xFF60A5FA))
    val placeholderBg = ColorProvider(day = Color(0xFFEEEEF2), night = Color(0xFF1B1B22))

    val openPhotoIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(MainActivity.EXTRA_ROUTE, MainActivity.ROUTE_PHOTO)
    }
    val speakIntent = Intent(context, PolaroidSpeakReceiver::class.java).apply {
        putExtra(PolaroidSpeakReceiver.EXTRA_TEXT, "$word. $exampleEn")
    }

    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(20.dp)
            .background(frameBg)
            .padding(10.dp)
            .clickable(actionStartActivity(openPhotoIntent)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left Polaroid photo area
        Box(
            modifier = GlanceModifier
                .width(106.dp)
                .fillMaxHeight()
                .cornerRadius(12.dp)
                .background(placeholderBg),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(
                    provider = ImageProvider(bitmap),
                    contentDescription = word,
                    contentScale = ContentScale.Crop,
                    modifier = GlanceModifier.fillMaxSize()
                )
            } else {
                Text(
                    text = "拍一张",
                    style = TextStyle(color = muted, fontSize = 12.sp)
                )
            }
        }

        Spacer(modifier = GlanceModifier.width(12.dp))

        // Right caption area
        Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
            Text(
                text = dateStr,
                style = TextStyle(
                    color = muted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = word,
                style = TextStyle(
                    color = ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
            Text(
                text = zhMeaning,
                style = TextStyle(color = muted, fontSize = 11.5.sp),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(6.dp))
            Text(
                text = exampleEn,
                style = TextStyle(color = ink, fontSize = 11.5.sp),
                maxLines = 2
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            if (hasSnap) {
                Box(
                    modifier = GlanceModifier
                        .height(28.dp)
                        .cornerRadius(14.dp)
                        .background(pillBg)
                        .padding(horizontal = 12.dp)
                        .clickable(actionSendBroadcast(speakIntent)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "朗读例句",
                        style = TextStyle(
                            color = accentInk,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }
        }
    }
}

class PolaroidWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PolaroidWidget()
}
