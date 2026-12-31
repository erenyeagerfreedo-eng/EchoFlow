package com.echoflow.app.ui.components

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoflow.app.data.local.BuddyMemoryEntity
import com.echoflow.app.data.remote.ChatTurn
import com.echoflow.app.data.remote.SpeakingReviewCard
import com.echoflow.app.ui.theme.EchoTheme

@Composable
fun BuddyHeaderBar(
    memoryCount: Int,
    canReset: Boolean,
    glassSurface: Color,
    glassBorder: Color,
    onResetChat: () -> Unit,
    onOpenMemory: () -> Unit,
    onRequestReview: () -> Unit
) {
    val colors = EchoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            "口语老友",
            color = colors.ink,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.4).sp
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (canReset) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(glassSurface)
                        .border(0.6.dp, glassBorder, CircleShape)
                        .clickable(onClick = onResetChat),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "新话题", tint = colors.muted, modifier = Modifier.size(16.dp))
                }
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(glassSurface)
                    .border(0.6.dp, glassBorder, CircleShape)
                    .clickable(onClick = onOpenMemory)
                    .padding(horizontal = 11.dp, vertical = 7.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Psychology, contentDescription = null, tint = colors.cobalt, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("记忆 $memoryCount", color = colors.ink, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.cobalt.copy(alpha = if (colors.isDark) 0.20f else 0.12f))
                    .border(0.6.dp, colors.cobalt.copy(alpha = 0.26f), CircleShape)
                    .clickable(onClick = onRequestReview)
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
}

@Composable
fun BuddyOrbSection(
    orbState: OrbState,
    micAmp: Float,
    vadPartial: String,
    boosted: Boolean,
    inCallMode: Boolean,
    isSingleMicRecording: Boolean,
    onFinishSpeakingNow: () -> Unit
) {
    val colors = EchoTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        VoiceOrb(
            state = orbState,
            accentColor = colors.cobalt,
            amplitude = micAmp,
            isDark = colors.isDark,
            modifier = Modifier.size(136.dp)
        )
        HarmonicSpectrumRibbon(
            state = orbState,
            accentColor = colors.cobalt,
            amplitude = micAmp,
            isDark = colors.isDark,
            modifier = Modifier.width(188.dp).height(24.dp)
        )
        val orbHint = when {
            orbState == OrbState.LISTENING && vadPartial.isNotBlank() -> vadPartial.takeLast(40)
            orbState == OrbState.LISTENING && isSingleMicRecording -> "正在听，说完再点一次即可发送..."
            orbState == OrbState.LISTENING && inCallMode -> "正在听（停顿 1.5s 自动发送）..."
            orbState == OrbState.LISTENING -> "正在听..."
            orbState == OrbState.THINKING -> "思考中..."
            orbState == OrbState.SPEAKING -> "说话中"
            else -> ""
        }
        if (orbHint.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 24.dp)
            ) {
                Text(
                    text = orbHint,
                    color = if (boosted) colors.cobalt else colors.muted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (orbState == OrbState.LISTENING) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.cobalt.copy(alpha = 0.14f))
                            .border(0.6.dp, colors.cobalt.copy(alpha = 0.35f), CircleShape)
                            .clickable(onClick = onFinishSpeakingNow)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("说完发送", color = colors.cobalt, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
fun BuddyReviewSection(
    visible: Boolean,
    reviewCards: List<SpeakingReviewCard>,
    onClose: () -> Unit,
    onSpeak: (String) -> Unit,
    onSaveCard: (SpeakingReviewCard) -> Unit
) {
    val colors = EchoTheme.colors
    AnimatedVisibility(visible = visible && reviewCards.isNotEmpty()) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("左右划动翻阅诊断卡", color = colors.muted, fontSize = 12.sp)
                IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("CARD ${idx + 1} / $total", color = colors.cobalt, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.cobalt.copy(alpha = 0.12f))
                                .clickable { onSaveCard(card) }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(Icons.Rounded.BookmarkAdd, contentDescription = "存词", tint = colors.cobalt, modifier = Modifier.size(13.dp))
                            Text("存词", color = colors.cobalt, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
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
                            .clickable { onSpeak(card.naturalDaily) }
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
}

@Composable
fun BuddyChatBubbleList(
    turns: List<ChatTurn>,
    translations: Map<Int, String>,
    hiddenTranslations: Set<Int>,
    translatingIndices: Set<Int>,
    listState: LazyListState,
    glassSurface: Color,
    glassBorder: Color,
    onSpeakTurn: (String) -> Unit,
    onToggleTranslate: (Int, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = EchoTheme.colors
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
    ) {
        itemsIndexed(turns) { idx, turn ->
            val isUser = turn.role == "user"
            val cachedZh = translations[idx]
            val showZh = !cachedZh.isNullOrBlank() && idx !in hiddenTranslations
            val isTranslating = idx in translatingIndices
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(if (isUser) 0.78f else 0.92f)
                        .clip(RoundedCornerShape(if (isUser) 20.dp else 12.dp))
                        .background(if (isUser) glassSurface else Color.Transparent)
                        .then(
                            if (isUser) Modifier.border(0.6.dp, glassBorder, RoundedCornerShape(20.dp))
                            else Modifier
                        )
                        .clickable(enabled = !isUser) { onSpeakTurn(turn.content) }
                        .padding(horizontal = if (isUser) 15.dp else 2.dp, vertical = if (isUser) 10.dp else 4.dp)
                ) {
                    Text(
                        text = turn.content,
                        color = if (isUser) colors.ink else colors.ink.copy(alpha = 0.92f),
                        fontSize = if (isUser) 14.5.sp else 16.sp,
                        lineHeight = if (isUser) 21.sp else 24.sp
                    )
                    if (showZh) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = cachedZh.orEmpty(),
                            color = colors.muted,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                    if (!isUser) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(glassSurface)
                                    .clickable { onSpeakTurn(turn.content) }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "朗读", tint = colors.muted, modifier = Modifier.size(12.dp))
                                Text("朗读", color = colors.muted, fontSize = 10.5.sp)
                            }
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (showZh) colors.cobalt.copy(alpha = 0.14f) else glassSurface)
                                    .clickable(enabled = !isTranslating) { onToggleTranslate(idx, turn.content) }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Translate,
                                    contentDescription = "译文",
                                    tint = if (showZh) colors.cobalt else colors.muted,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = when {
                                        isTranslating -> "翻译中…"
                                        showZh -> "隐藏译文"
                                        else -> "译文"
                                    },
                                    color = if (showZh) colors.cobalt else colors.muted,
                                    fontSize = 10.5.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BuddyComposerDock(
    inCallMode: Boolean,
    isSingleMicRecording: Boolean,
    inputText: String,
    glassSurface: Color,
    glassBorder: Color,
    onInputChange: (String) -> Unit,
    onToggleCall: () -> Unit,
    onToggleSingleMic: () -> Unit,
    onSendText: () -> Unit
) {
    val colors = EchoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (inCallMode) colors.danger else colors.cobalt)
                .clickable(onClick = onToggleCall),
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
                .background(if (isSingleMicRecording) colors.danger else glassSurface)
                .border(0.6.dp, if (isSingleMicRecording) colors.danger else glassBorder, CircleShape)
                .clickable(onClick = onToggleSingleMic),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isSingleMicRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                contentDescription = if (isSingleMicRecording) "说完发送" else "单次离线语音",
                tint = if (isSingleMicRecording) Color.White else colors.ink,
                modifier = Modifier.size(20.dp)
            )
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
                    onValueChange = onInputChange,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (inputText.isNotBlank()) onSendText()
                    }),
                    textStyle = TextStyle(color = colors.ink, fontSize = 14.sp),
                    cursorBrush = SolidColor(colors.cobalt),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            IconButton(onClick = onSendText, enabled = inputText.isNotBlank(), modifier = Modifier.size(28.dp)) {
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BuddyMemorySheet(
    memories: List<BuddyMemoryEntity>,
    newMemoryText: String,
    onNewMemoryTextChange: (String) -> Unit,
    onAddMemory: () -> Unit,
    onDeleteMemory: (BuddyMemoryEntity) -> Unit,
    onLongClickMemory: (BuddyMemoryEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = EchoTheme.colors
    val haptic = LocalHapticFeedback.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                        onValueChange = onNewMemoryTextChange,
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
                        .clickable(onClick = onAddMemory),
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
                                onLongClickMemory(mem)
                            }
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(mem.factText, color = colors.ink, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onDeleteMemory(mem) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", tint = colors.muted, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun BuddyDeleteMemoryDialog(
    memory: BuddyMemoryEntity,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = EchoTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.muted,
        title = { Text("删除这条记忆？", fontWeight = FontWeight.SemiBold) },
        text = { Text(memory.factText) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("删除", color = colors.danger, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = colors.muted)
            }
        }
    )
}
