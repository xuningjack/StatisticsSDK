package com.jack.statistics.core

import com.jack.statistics.core.engine.TimeCalibrator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TimeCalibratorTest {

    @Test
    fun staysMonotonicEvenWhenDeviceWallClockIsTampered() {
        val calibrator = TimeCalibrator()
        assertFalse(calibrator.isCalibrated())
        assertEquals(5000L, calibrator.calibratedTimeMillis(clientEpochMs = 5000L, currentMonotonicMs = 100L))

        // 服务端返回精准时间 1_800_000_000_000L，此时单调时钟为 10_000ms
        calibrator.syncServerTime(serverTimeMs = 1_800_000_000_000L, currentMonotonicMs = 10_000L)
        assertTrue(calibrator.isCalibrated())

        // 模拟用户将本地时钟往回拨了一整年，但单调时钟正常前进 2500ms
        val tamperedWallClock = 1_700_000_000_000L
        val calibrated = calibrator.calibratedTimeMillis(
            clientEpochMs = tamperedWallClock,
            currentMonotonicMs = 12_500L
        )
        assertEquals(1_800_000_002_500L, calibrated)
    }
}
