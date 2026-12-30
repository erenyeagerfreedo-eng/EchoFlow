package com.echoflow.app.ui.screens

import kotlin.math.abs

data class BubbleAnchorInput(
    val id: Long,
    val axFrac: Float,
    val ayFrac: Float,
    val estWidthPx: Float = 0f
)

data class BubblePlacement(
    val id: Long,
    val axPx: Float,
    val ayPx: Float,
    val bxPx: Float,
    val byPx: Float,
    val widthPx: Float = 0f,
    val heightPx: Float = 0f
)

/**
 * 纯 Kotlin 防重叠 & 防遮挡锚点停靠算法（JVM 可单元测试）：
 * 1. 按每条词泡真实估算宽度进行外围初始停靠（自动避开上下边界）；
 * 2. 12 轮联合松弛：既消除词泡之间的重叠，也把所有词泡推离任意物体锚点，
 *    确保每个编号靶点和物体本体 100% 清晰可见。
 */
object BubbleLayoutSolver {

    fun solve(
        anchors: List<BubbleAnchorInput>,
        boxWidthPx: Float,
        boxHeightPx: Float,
        bubbleWidthPx: Float,
        bubbleHeightPx: Float,
        marginPx: Float,
        gapPx: Float = 10f,
        anchorClearancePx: Float = 22f
    ): List<BubblePlacement> {
        if (anchors.isEmpty() || boxWidthPx <= 1f || boxHeightPx <= 1f) return emptyList()

        val halfH = bubbleHeightPx / 2f
        val minBy = (marginPx + halfH).coerceAtMost(boxHeightPx / 2f)
        val maxBy = (boxHeightPx - marginPx - halfH).coerceAtLeast(boxHeightPx / 2f)

        val items = anchors.mapIndexed { idx, a ->
            val w = (if (a.estWidthPx > 1f) a.estWidthPx else bubbleWidthPx)
                .coerceAtMost((boxWidthPx - marginPx * 2f).coerceAtLeast(bubbleHeightPx))
            val halfW = w / 2f
            val minBx = (marginPx + halfW).coerceAtMost(boxWidthPx / 2f)
            val maxBx = (boxWidthPx - marginPx - halfW).coerceAtLeast(boxWidthPx / 2f)

            val ax = (a.axFrac.coerceIn(0.06f, 0.94f)) * boxWidthPx
            val ay = (a.ayFrac.coerceIn(0.08f, 0.92f)) * boxHeightPx

            // 初始向锚点上下外围扇形停靠，远离画面中心物体本体
            val preferAbove = if (idx % 2 == 0) ay > boxHeightPx * 0.24f else ay > boxHeightPx * 0.78f
            val verticalOffset = bubbleHeightPx * (2.05f + (idx / 2) * 1.15f)
            val initBy = (if (preferAbove) ay - verticalOffset else ay + verticalOffset)
                .coerceIn(minBy, maxBy)
            val horizontalSpread = when (idx % 3) {
                0 -> -w * 0.22f
                1 -> w * 0.22f
                else -> 0f
            }
            val pushX = if (ax < boxWidthPx * 0.5f) horizontalSpread - halfW * 0.12f else horizontalSpread + halfW * 0.12f
            val initBx = (ax + pushX).coerceIn(minBx, maxBx)

            MutableNode(
                id = a.id,
                ax = ax,
                ay = ay,
                bx = initBx,
                by = initBy,
                w = w,
                h = bubbleHeightPx,
                minBx = minBx,
                maxBx = maxBx,
                minBy = minBy,
                maxBy = maxBy
            )
        }

        // 12 轮联合碰撞松弛（词泡↔词泡 + 词泡↔所有锚点靶点）
        repeat(12) {
            // A. 词泡与词泡互相排开（按各自真实估算宽度）
            for (i in 0 until items.size) {
                for (j in i + 1 until items.size) {
                    val a = items[i]
                    val b = items[j]
                    val minDistX = (a.w + b.w) / 2f + gapPx
                    val minDistY = (a.h + b.h) / 2f + gapPx
                    val dx = b.bx - a.bx
                    val dy = b.by - a.by
                    val overlapX = minDistX - abs(dx)
                    val overlapY = minDistY - abs(dy)
                    if (overlapX > 0f && overlapY > 0f) {
                        if (overlapY <= overlapX * 1.35f) {
                            val dir = if (dy > 0f || (dy == 0f && i < j)) 1f else -1f
                            val shift = overlapY / 2f + 1.5f
                            a.by = (a.by - dir * shift).coerceIn(a.minBy, a.maxBy)
                            b.by = (b.by + dir * shift).coerceIn(b.minBy, b.maxBy)
                        } else {
                            val dir = if (dx > 0f || (dx == 0f && i < j)) 1f else -1f
                            val shift = overlapX / 2f + 1.5f
                            a.bx = (a.bx - dir * shift).coerceIn(a.minBx, a.maxBx)
                            b.bx = (b.bx + dir * shift).coerceIn(b.minBx, b.maxBx)
                        }
                    }
                }
            }

            // B. 每个词泡排开画面中的任意锚点，避免盖住任何编号靶点
            for (i in 0 until items.size) {
                val bubble = items[i]
                val reqX = bubble.w / 2f + anchorClearancePx
                val reqY = bubble.h / 2f + anchorClearancePx
                for (j in 0 until items.size) {
                    val anchor = items[j]
                    val dx = bubble.bx - anchor.ax
                    val dy = bubble.by - anchor.ay
                    val penX = reqX - abs(dx)
                    val penY = reqY - abs(dy)
                    if (penX > 0f && penY > 0f) {
                        // 优先沿垂直方向推离（代价更小，且保持横坐标尽量贴近物体）
                        val canPushUp = (bubble.by - penY - 2f) >= bubble.minBy
                        val canPushDown = (bubble.by + penY + 2f) <= bubble.maxBy
                        if (penY <= penX * 1.15f && (canPushUp || canPushDown)) {
                            val dirY = when {
                                dy < -1f && canPushUp -> -1f
                                dy > 1f && canPushDown -> 1f
                                canPushUp && !canPushDown -> -1f
                                !canPushUp && canPushDown -> 1f
                                bubble.by <= anchor.ay -> -1f
                                else -> 1f
                            }
                            bubble.by = (bubble.by + dirY * (penY + 2f)).coerceIn(bubble.minBy, bubble.maxBy)
                        } else {
                            val dirX = if (dx >= 0f) 1f else -1f
                            bubble.bx = (bubble.bx + dirX * (penX + 2f)).coerceIn(bubble.minBx, bubble.maxBx)
                        }
                    }
                }
            }
        }

        return items.map {
            BubblePlacement(
                id = it.id,
                axPx = it.ax,
                ayPx = it.ay,
                bxPx = it.bx,
                byPx = it.by,
                widthPx = it.w,
                heightPx = it.h
            )
        }
    }

    private class MutableNode(
        val id: Long,
        val ax: Float,
        val ay: Float,
        var bx: Float,
        var by: Float,
        val w: Float,
        val h: Float,
        val minBx: Float,
        val maxBx: Float,
        val minBy: Float,
        val maxBy: Float
    )
}
