// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.scanner.inertial

import org.junit.Assert.assertTrue
import org.junit.Test

class GyroSourceTest {
    /**
     * Regression: registering faster than 200 Hz (e.g. SENSOR_DELAY_FASTEST = 0 us) throws SecurityException on
     * Android 12+ for apps targeting API 31+ without HIGH_SAMPLING_RATE_SENSORS, which broke camera start-up.
     */
    @Test fun samplingPeriodStaysWithinThePlatformLimitForPermissionlessApps() {
        assertTrue(GyroSource.SAMPLING_PERIOD_US >= 5_000)
    }
}
