package com.echoflow.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.audio.ChineseVoiceSpeaker
import com.echoflow.app.data.audio.TtsSpeaker
import com.echoflow.app.data.local.VocabCardEntity
import com.echoflow.app.data.settings.AppSettings
import com.echoflow.app.ui.theme.EchoTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 通勤 2 分钟「盲听复习」面板：
 * 自动循环：读英文 → 静默回想 2 秒 → 读中文释义 → 读英文巩固 → 下一条。
 */
@Composable
fun AudioReviewPanel(
    items: List<VocabCardEntity>,
    settings: AppSettings,
    tts: TtsSpeaker,
    sheetCardBg: androidx.compose.ui.graphics.Color,
    sheetAccent: androidx.compose.ui.graphics.Color,
    onMarkGood: (VocabCardEntity) -> Unit,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val colors = EchoTheme.colors
    val scope = rememberCoroutineScope()
    val chineseSpeaker = remember { ChineseVoiceSpeaker(context, settings.externalTtsPackage) }

    var currentIdx by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }
    var stepLabel by remember { mutableStateOf("准备中…") }
    var showAnswer by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            tts.stop()
            chineseSpeaker.shutdown()
        }
    }

    val safeCard = items.getOrNull(currentIdx)

    LaunchedEffect(currentIdx, isPlaying, items.size) {
        if (!isPlaying) {
            stepLabel = "已暂停"
            return@LaunchedEffect
        }
        val card = items.getOrNull(currentIdx) ?: run {
            onFinished()
            return@LaunchedEffect
        }
        showAnswer = false
        stepLabel = "1/3 · 先盲听英文"
        tts.speakEnglishBlocking(card.word, settings.ttsSpeed, settings.voiceId)
        delay(220L)
        if (!isPlaying) return@LaunchedEffect

        stepLabel = "2/3 · 默想中文意思…"
        delay(1900L)
        if (!isPlaying) return@LaunchedEffect

        showAnswer = true
        stepLabel = "3/3 · 释义与原句"
        if (card.zhMeaning.isNotBlank()) {
            val spokeZh = chineseSpeaker.speakChineseUnified(card.zhMeaning, settings, tts)
            if (!spokeZh) tts.speakChineseBlocking(card.zhMeaning, settings.chineseVoiceId)
            delay(200L)
        }
        if (!isPlaying) return@LaunchedEffect

        val confirmLine = card.exampleEn.ifBlank { card.word }
        tts.speakEnglishBlocking(confirmLine, settings.ttsSpeed, settings.voiceId)
        delay(700L)
        if (!isPlaying) return@LaunchedEffect

        if (currentIdx + 1 < items.size) {
            currentIdx += 1
        } else {
            isPlaying = false
            stepLabel = "本轮盲听已完成"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(sheetCardBg)
            .border(0.5.dp, colors.hairline, RoundedCornerShape(22.dp))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "${currentIdx + 1}/${items.size} · $stepLabel",
            color = sheetAccent,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.5.sp
        )
        Text(
            text = safeCard?.word.orEmpty(),
            color = colors.ink,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        if (showAnswer && safeCard != null) {
            Text(
                text = safeCard.zhMeaning,
                color = colors.muted,
                fontSize = 14.5.sp,
                textAlign = TextAlign.Center
            )
            if (safeCard.exampleEn.isNotBlank()) {
                Text(
                    text = safeCard.exampleEn,
                    color = colors.ink.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Text(
                text = "闭眼听 · 即将揭晓释义",
                color = colors.subtleInk,
                fontSize = 12.5.sp
            )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceSubtle)
                    .clickable {
                        if (safeCard != null) {
                            onMarkGood(safeCard)
                            if (currentIdx + 1 < items.size) currentIdx += 1 else onFinished()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Check, contentDescription = "记住了", tint = colors.positive, modifier = Modifier.size(20.dp))
            }
            Spacer(modifier = Modifier.width(18.dp))
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(colors.ink)
                    .clickable {
                        if (isPlaying) {
                            tts.stop()
                            chineseSpeaker.stop()
                            isPlaying = false
                        } else {
                            if (stepLabel == "本轮盲听已完成") currentIdx = 0
                            isPlaying = true
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "继续",
                    tint = colors.canvas,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.width(18.dp))
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceSubtle)
                    .clickable {
                        scope.launch {
                            tts.stop()
                            chineseSpeaker.stop()
                            if (currentIdx + 1 < items.size) currentIdx += 1 else currentIdx = 0
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "下一条", tint = colors.ink, modifier = Modifier.size(20.dp))
            }
        }
    }
}
