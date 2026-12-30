package com.echoflow.app.data.caption

/**
 * Fixed-capacity circular buffer storing recent 16-bit mono PCM samples.
 * Used to slice the last ~15 seconds when the user taps "抓这句" during live listening.
 */
class PcmRingBuffer(val capacitySamples: Int) {
    init {
        require(capacitySamples > 0) { "capacitySamples must be positive" }
    }

    private val buffer = ShortArray(capacitySamples)
    private var writePos = 0
    private var size = 0

    @Synchronized
    fun append(samples: ShortArray, count: Int = samples.size) {
        if (count <= 0) return
        val n = count.coerceAtMost(samples.size)
        if (n >= capacitySamples) {
            val offset = n - capacitySamples
            System.arraycopy(samples, offset, buffer, 0, capacitySamples)
            writePos = 0
            size = capacitySamples
            return
        }
        val firstPart = (capacitySamples - writePos).coerceAtMost(n)
        System.arraycopy(samples, 0, buffer, writePos, firstPart)
        val remaining = n - firstPart
        if (remaining > 0) {
            System.arraycopy(samples, firstPart, buffer, 0, remaining)
        }
        writePos = (writePos + n) % capacitySamples
        size = (size + n).coerceAtMost(capacitySamples)
    }

    @Synchronized
    fun snapshotLast(maxSamples: Int = capacitySamples): ShortArray {
        val count = maxSamples.coerceAtLeast(0).coerceAtMost(size)
        if (count == 0) return ShortArray(0)
        val out = ShortArray(count)
        var startPos = writePos - count
        if (startPos < 0) startPos += capacitySamples

        val firstPart = (capacitySamples - startPos).coerceAtMost(count)
        System.arraycopy(buffer, startPos, out, 0, firstPart)
        val remaining = count - firstPart
        if (remaining > 0) {
            System.arraycopy(buffer, 0, out, firstPart, remaining)
        }
        return out
    }

    @Synchronized
    fun availableSamples(): Int = size

    @Synchronized
    fun clear() {
        writePos = 0
        size = 0
    }
}
