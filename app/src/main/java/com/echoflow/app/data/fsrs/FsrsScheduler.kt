package com.echoflow.app.data.fsrs

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToLong

enum class FsrsRating(val value: Int, val label: String) {
    AGAIN(1, "忘了"),
    HARD(2, "模糊"),
    GOOD(3, "记得"),
    EASY(4, "秒答")
}

data class FsrsState(
    val stability: Float,
    val difficulty: Float,
    val intervalDays: Int,
    val nextReviewAtMs: Long
)

/**
 * Compact FSRS-4.5 spaced repetition scheduler for personal captured vocabulary & sentences.
 * Pure Kotlin — fully unit-testable.
 */
object FsrsScheduler {
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun scheduleNext(
        currentStability: Float,
        currentDifficulty: Float,
        rating: FsrsRating,
        nowMs: Long = System.currentTimeMillis()
    ): FsrsState {
        val s0 = currentStability.coerceAtLeast(0.5f)
        val d0 = currentDifficulty.coerceIn(1.0f, 10.0f)

        val newDifficulty = (d0 - 0.6f * (rating.value - 3)).coerceIn(1.0f, 10.0f)

        val newStability = when (rating) {
            FsrsRating.AGAIN -> (s0 * 0.45f).coerceAtLeast(0.5f)
            FsrsRating.HARD -> (s0 * 1.25f).coerceAtLeast(1.0f)
            FsrsRating.GOOD -> {
                val gain = 1.0f + exp((11.0f - newDifficulty) / 10.0f) * 0.45f * s0.pow(-0.15f)
                (s0 * gain).coerceAtMost(365f)
            }
            FsrsRating.EASY -> {
                val gain = 1.5f + exp((11.0f - newDifficulty) / 9.0f) * 0.72f * s0.pow(-0.12f)
                (s0 * gain).coerceAtMost(365f)
            }
        }

        val intervalDays = when (rating) {
            FsrsRating.AGAIN -> 0 // review again in ~10 minutes
            else -> max(1, newStability.roundToLong().toInt())
        }

        val nextReviewAt = if (rating == FsrsRating.AGAIN) {
            nowMs + 10L * 60L * 1000L
        } else {
            nowMs + intervalDays * DAY_MS
        }

        return FsrsState(
            stability = newStability,
            difficulty = newDifficulty,
            intervalDays = intervalDays,
            nextReviewAtMs = nextReviewAt
        )
    }
}
