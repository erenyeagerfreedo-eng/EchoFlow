package com.echoflow.app

import com.echoflow.app.ui.screens.BubbleAnchorInput
import com.echoflow.app.ui.screens.BubbleLayoutSolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BubbleLayoutSolverTest {

    @Test
    fun separatesOverlappingAnchorsAndKeepsInsideBounds() {
        val anchors = listOf(
            BubbleAnchorInput(1L, 0.50f, 0.50f),
            BubbleAnchorInput(2L, 0.50f, 0.50f),
            BubbleAnchorInput(3L, 0.51f, 0.52f)
        )
        val boxW = 900f
        val boxH = 1200f
        val bw = 220f
        val bh = 72f
        val margin = 20f

        val placed = BubbleLayoutSolver.solve(anchors, boxW, boxH, bw, bh, margin)
        assertEquals(3, placed.size)

        placed.forEach { p ->
            assertTrue(p.bxPx >= margin + bw / 2f - 0.5f)
            assertTrue(p.bxPx <= boxW - margin - bw / 2f + 0.5f)
            assertTrue(p.byPx >= margin + bh / 2f - 0.5f)
            assertTrue(p.byPx <= boxH - margin - bh / 2f + 0.5f)
        }

        for (i in 0 until placed.size) {
            for (j in i + 1 until placed.size) {
                val dx = abs(placed[i].bxPx - placed[j].bxPx)
                val dy = abs(placed[i].byPx - placed[j].byPx)
                assertTrue("bubbles $i and $j overlapped: dx=$dx dy=$dy", dx >= bw * 0.9f || dy >= bh * 0.9f)
            }
        }
    }

    @Test
    fun bubblesNeverCoverAnyAnchorPoint() {
        val anchors = listOf(
            BubbleAnchorInput(1L, 0.45f, 0.49f, estWidthPx = 160f),
            BubbleAnchorInput(2L, 0.52f, 0.51f, estWidthPx = 280f),
            BubbleAnchorInput(3L, 0.50f, 0.53f, estWidthPx = 240f)
        )
        val boxW = 960f
        val boxH = 1280f
        val bh = 74f
        val margin = 24f

        val placed = BubbleLayoutSolver.solve(anchors, boxW, boxH, 220f, bh, margin, gapPx = 10f, anchorClearancePx = 22f)
        assertEquals(3, placed.size)

        // 任意词泡矩形不覆盖任意锚点中心
        placed.forEach { bubble ->
            placed.forEach { anchor ->
                val insideX = abs(bubble.bxPx - anchor.axPx) < bubble.widthPx / 2f
                val insideY = abs(bubble.byPx - anchor.ayPx) < bubble.heightPx / 2f
                assertTrue(
                    "bubble ${bubble.id} covers anchor ${anchor.id} (bx=${bubble.bxPx}, by=${bubble.byPx}, ax=${anchor.axPx}, ay=${anchor.ayPx})",
                    !(insideX && insideY)
                )
            }
        }

        // 任意不同宽词泡互不重叠
        for (i in 0 until placed.size) {
            for (j in i + 1 until placed.size) {
                val dx = abs(placed[i].bxPx - placed[j].bxPx)
                val dy = abs(placed[i].byPx - placed[j].byPx)
                val minX = (placed[i].widthPx + placed[j].widthPx) / 2f
                val minY = (placed[i].heightPx + placed[j].heightPx) / 2f
                assertTrue("variable-width bubbles $i and $j overlapped: dx=$dx dy=$dy", dx >= minX * 0.92f || dy >= minY * 0.92f)
            }
        }
    }
}
