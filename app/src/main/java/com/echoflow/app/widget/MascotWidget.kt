package com.echoflow.app.widget

import android.content.Context
import android.content.Intent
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
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.echoflow.app.MainActivity
import com.echoflow.app.R
import com.echoflow.app.data.local.EchoDatabase
import java.time.LocalDate
import java.time.LocalTime

class MascotWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val dao = EchoDatabase.getInstance(context).echoDao()
        val today = dao.getActivityForDate(LocalDate.now().toString())
        val minutes = (today?.listenSeconds ?: 0) / 60
        val photos = today?.photoCount ?: 0

        val hour = LocalTime.now().hour
        val (greeting, line) = when {
            hour in 5..11 -> "GOOD MORNING" to "Ready for a quick 5-min listen?"
            hour in 12..17 -> "GOOD AFTERNOON" to "Snap something new on your walk."
            hour in 18..22 -> "GOOD EVENING" to "Headphones on, zero pressure."
            else -> "LATE NIGHT FM" to "Rest well, catch you tomorrow."
        }

        provideContent {
            MascotWidgetContent(
                greeting = greeting,
                line = line,
                minutes = minutes,
                photos = photos,
                context = context
            )
        }
    }
}

@Composable
private fun MascotWidgetContent(
    greeting: String,
    line: String,
    minutes: Int,
    photos: Int,
    context: Context
) {
    val bgColor = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF121216))
    val inkColor = ColorProvider(day = Color(0xFF09090B), night = Color(0xFFF5F5F7))
    val mutedColor = ColorProvider(day = Color(0xFF686870), night = Color(0xFF8E8E98))
    val pillBg = ColorProvider(day = Color(0xFFEEEEF2), night = Color(0xFF1E1E26))
    val accentBg = ColorProvider(day = Color(0xFF111115), night = Color(0xFFF5F5F7))
    val onAccent = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF08080A))

    val podcastIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(MainActivity.EXTRA_ROUTE, MainActivity.ROUTE_TODAY_PODCAST)
    }
    val photoIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(MainActivity.EXTRA_ROUTE, MainActivity.ROUTE_PHOTO)
    }

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(bgColor)
            .padding(14.dp)
    ) {
        Column(modifier = GlanceModifier.fillMaxSize()) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_fox_mascot_light),
                    contentDescription = "Echo Fox",
                    modifier = GlanceModifier.size(52.dp)
                )
                Spacer(modifier = GlanceModifier.width(10.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = greeting,
                        style = TextStyle(
                            color = mutedColor,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = line,
                        style = TextStyle(
                            color = inkColor,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 2
                    )
                    Spacer(modifier = GlanceModifier.height(3.dp))
                    Text(
                        text = "今日听懂 ${minutes}m · 拍识 $photos 张",
                        style = TextStyle(
                            color = mutedColor,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            }

            Spacer(modifier = GlanceModifier.defaultWeight())

            Row(modifier = GlanceModifier.fillMaxWidth()) {
                Box(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .height(34.dp)
                        .cornerRadius(17.dp)
                        .background(accentBg)
                        .clickable(actionStartActivity(podcastIntent)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "▶ 播今日播客",
                        style = TextStyle(
                            color = onAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
                Spacer(modifier = GlanceModifier.width(8.dp))
                Box(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .height(34.dp)
                        .cornerRadius(17.dp)
                        .background(pillBg)
                        .clickable(actionStartActivity(photoIntent)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "拍识物",
                        style = TextStyle(
                            color = inkColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }
        }
    }
}

class MascotWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MascotWidget()
}
