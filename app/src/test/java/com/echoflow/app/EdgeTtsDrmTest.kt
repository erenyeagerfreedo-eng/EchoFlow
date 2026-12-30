package com.echoflow.app

import com.echoflow.app.data.audio.EdgeTtsDrm
import org.junit.Assert.assertEquals
import org.junit.Test

class EdgeTtsDrmTest {

    @Test
    fun generatesExactSecMsGecV2GoldenVectors() {
        assertEquals(
            "2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2",
            EdgeTtsDrm.generateSecMsGecV2(1700000000.0)
        )
        assertEquals(
            "E444E29F17FFE375-63C95662F7F9835FC1A36F925E81E5FA4CA4793FEB5A10DA376C9701DC2C3A04",
            EdgeTtsDrm.generateSecMsGecV2(1767100000.0)
        )
    }
}
