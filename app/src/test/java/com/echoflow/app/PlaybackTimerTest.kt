package com.echoflow.app

import com.echoflow.app.data.audio.HonestPlaybackTracker
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackTimerTest {

    @Test
    fun countsOnlyRealWholeSeconds() {
        val tracker = HonestPlaybackTracker()
        assertEquals(0, tracker.recordElapsedMs(400))
        assertEquals(0, tracker.recordElapsedMs(450))
        assertEquals(1, tracker.recordElapsedMs(250)) // total 1100 -> 1s, 100ms left
        assertEquals(0, tracker.recordElapsedMs(500)) // total 600
        assertEquals(2, tracker.recordElapsedMs(2100)) // total 2700 -> 2s, 700ms left
        assertEquals(0, tracker.recordElapsedMs(-100))
    }

    @Test
    fun formatsHonestGoalProgress() {
        assertEquals("0s / 10m", HonestPlaybackTracker.formatGoalProgress(0, 10))
        assertEquals("24s / 10m", HonestPlaybackTracker.formatGoalProgress(24, 10))
        assertEquals("2m 15s / 10m", HonestPlaybackTracker.formatGoalProgress(135, 10))
        assertEquals("10m / 10m", HonestPlaybackTracker.formatGoalProgress(600, 10))
    }

    @Test
    fun formatsLifetimeTotalListen() {
        assertEquals("0m", HonestPlaybackTracker.formatTotalListenShort(0))
        assertEquals("45s", HonestPlaybackTracker.formatTotalListenShort(45))
        assertEquals("1m", HonestPlaybackTracker.formatTotalListenShort(60))
        assertEquals("42m", HonestPlaybackTracker.formatTotalListenShort(2520))
        assertEquals("1.0h", HonestPlaybackTracker.formatTotalListenShort(3600))
        assertEquals("12.5h", HonestPlaybackTracker.formatTotalListenShort(45000))

        assertEquals("0 分钟", HonestPlaybackTracker.formatTotalListenDetail(0))
        assertEquals("45 秒", HonestPlaybackTracker.formatTotalListenDetail(45))
        assertEquals("1 分钟", HonestPlaybackTracker.formatTotalListenDetail(60))
        assertEquals("42 分钟", HonestPlaybackTracker.formatTotalListenDetail(2520))
        assertEquals("1.0 小时", HonestPlaybackTracker.formatTotalListenDetail(3600))
        assertEquals("12.5 小时", HonestPlaybackTracker.formatTotalListenDetail(45000))
    }
}
