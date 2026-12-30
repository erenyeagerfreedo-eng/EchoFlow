package com.echoflow.app

import com.echoflow.app.data.remote.ApiCostEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiCostEstimatorTest {

    @Test
    fun estimatesFlashCostProperly() {
        // 1M input + 1M output on flash = 0.5 + 2.0 = 2.5 yuan = 250 fen
        val fen = ApiCostEstimator.estimateFen("qwen-flash", 1_000_000, 1_000_000)
        assertEquals(250, fen)
        assertEquals("¥2.50", ApiCostEstimator.formatYuanFromFen(fen))
    }

    @Test
    fun estimatesVisionCostLowForSinglePhoto() {
        // Typical compressed photo ~1200 in, 300 out -> < 1 fen (rounds to 0 or 1)
        val fen = ApiCostEstimator.estimateFen("qwen-vl-plus", 1200, 300)
        assertTrue(fen in 0..2)
    }

    @Test
    fun formatsZeroCostClearly() {
        assertEquals("¥0.00", ApiCostEstimator.formatYuanFromFen(0))
    }
}
