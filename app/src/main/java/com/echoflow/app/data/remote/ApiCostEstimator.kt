package com.echoflow.app.data.remote

import kotlin.math.roundToInt

/**
 * Estimates RMB cost in "fen" (0.01 CNY) for transparent personal budget tracking.
 */
object ApiCostEstimator {
    /**
     * Returns estimated cost in fen (0.01 yuan). Minimum 0.
     * Note: actual billing is governed by the provider console; these are conservative estimates.
     */
    fun estimateFen(modelName: String, inputTokens: Int, outputTokens: Int): Int {
        val m = modelName.lowercase()
        val (inPerMillionCny, outPerMillionCny) = when {
            m.contains("omni") -> 1.5 to 4.5
            m.contains("vl-max") -> 2.0 to 8.0
            m.contains("vl") -> 1.0 to 10.0
            m.contains("deepseek") -> 2.0 to 8.0
            m.contains("gemini") -> 2.2 to 18.0
            m.contains("flash") -> 0.5 to 2.0
            else -> 1.0 to 4.0
        }
        val cny = (inputTokens / 1_000_000.0) * inPerMillionCny +
            (outputTokens / 1_000_000.0) * outPerMillionCny
        return (cny * 100.0).roundToInt().coerceAtLeast(0)
    }

    fun formatYuanFromFen(fen: Int): String {
        val yuan = fen / 100.0
        return if (fen == 0) "¥0.00" else String.format("¥%.2f", yuan)
    }
}
