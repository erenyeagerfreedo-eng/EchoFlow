package com.echoflow.app

import com.echoflow.app.data.caption.PcmRingBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmRingBufferTest {

    @Test
    fun snapshotsEmptyAndPartialBuffers() {
        val ring = PcmRingBuffer(capacitySamples = 10)
        assertEquals(0, ring.availableSamples())
        assertArrayEquals(shortArrayOf(), ring.snapshotLast(5))

        ring.append(shortArrayOf(1, 2, 3), 3)
        assertEquals(3, ring.availableSamples())
        assertArrayEquals(shortArrayOf(1, 2, 3), ring.snapshotLast(5))
        assertArrayEquals(shortArrayOf(2, 3), ring.snapshotLast(2))
    }

    @Test
    fun preservesOrderOnWraparound() {
        val ring = PcmRingBuffer(capacitySamples = 5)
        ring.append(shortArrayOf(10, 20, 30, 40), 4)
        ring.append(shortArrayOf(50, 60, 70), 3)
        assertEquals(5, ring.availableSamples())
        assertArrayEquals(shortArrayOf(30, 40, 50, 60, 70), ring.snapshotLast(5))
        assertArrayEquals(shortArrayOf(50, 60, 70), ring.snapshotLast(3))
    }

    @Test
    fun handlesAppendLargerThanCapacity() {
        val ring = PcmRingBuffer(capacitySamples = 4)
        ring.append(shortArrayOf(1, 2, 3, 4, 5, 6, 7), 7)
        assertEquals(4, ring.availableSamples())
        assertArrayEquals(shortArrayOf(4, 5, 6, 7), ring.snapshotLast(4))
    }
}
