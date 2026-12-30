package com.echoflow.app

import com.echoflow.app.data.fsrs.FsrsRating
import com.echoflow.app.data.fsrs.FsrsScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FsrsSchedulerTest {

    @Test
    fun againSchedulesShortRetryAndLowersStability() {
        val next = FsrsScheduler.scheduleNext(4.0f, 5.0f, FsrsRating.AGAIN, nowMs = 1000L)
        assertEquals(0, next.intervalDays)
        assertTrue(next.stability < 4.0f)
        assertTrue(next.nextReviewAtMs > 1000L)
    }

    @Test
    fun easyGrowsIntervalMoreThanGoodAndHard() {
        val hard = FsrsScheduler.scheduleNext(2.0f, 5.0f, FsrsRating.HARD, nowMs = 0L)
        val good = FsrsScheduler.scheduleNext(2.0f, 5.0f, FsrsRating.GOOD, nowMs = 0L)
        val easy = FsrsScheduler.scheduleNext(2.0f, 5.0f, FsrsRating.EASY, nowMs = 0L)
        assertTrue(easy.stability > good.stability)
        assertTrue(good.stability > hard.stability)
        assertTrue(easy.intervalDays >= good.intervalDays)
        assertTrue(good.intervalDays >= hard.intervalDays)
    }
}
