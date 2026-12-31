package com.echoflow.app

import com.echoflow.app.data.settings.PlaybackPositionStore
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPositionStoreTest {

    @Test
    fun upsertGetAndRemoveWork() {
        var raw = "{}"
        raw = PlaybackPositionStore.upsert(raw, "ep1", 45_000L)
        raw = PlaybackPositionStore.upsert(raw, "ep2", 120_000L)
        assertEquals(45_000L, PlaybackPositionStore.get(raw, "ep1"))
        assertEquals(120_000L, PlaybackPositionStore.get(raw, "ep2"))
        assertEquals(0L, PlaybackPositionStore.get(raw, "missing"))

        raw = PlaybackPositionStore.remove(raw, "ep1")
        assertEquals(0L, PlaybackPositionStore.get(raw, "ep1"))
        assertEquals(120_000L, PlaybackPositionStore.get(raw, "ep2"))
    }

    @Test
    fun capsAt100EntriesUsingLruEviction() {
        var raw = "{}"
        for (i in 1..110) {
            raw = PlaybackPositionStore.upsert(raw, "ep_$i", i * 1000L)
        }
        val parsed = PlaybackPositionStore.parse(raw)
        assertEquals(100, parsed.size)
        assertEquals(0L, PlaybackPositionStore.get(raw, "ep_1"))
        assertEquals(110_000L, PlaybackPositionStore.get(raw, "ep_110"))
    }

    @Test
    fun formatTimestampFormatsMmSs() {
        assertEquals("00:00", PlaybackPositionStore.formatTimestamp(0L))
        assertEquals("01:05", PlaybackPositionStore.formatTimestamp(65_000L))
        assertEquals("18:30", PlaybackPositionStore.formatTimestamp(1_110_000L))
    }
}
