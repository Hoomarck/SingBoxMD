package io.github.hoomarck.singboxmd.ui

import androidx.compose.ui.unit.dp
import io.github.hoomarck.singboxmd.ui.screens.TrafficWaveSpeed
import io.github.hoomarck.singboxmd.ui.screens.TrafficWavelength
import org.junit.Assert.assertEquals
import org.junit.Test

class OverviewTrafficWaveTest {
    @Test
    fun trafficWavelength_isAlways48dpRegardlessOfUsage() {
        assertEquals(48.dp, TrafficWavelength)
        assertEquals(48f, TrafficWavelength.value, 0f)
    }

    @Test
    fun trafficWaveSpeed_isAlways16dpAndExactlyOneWavePerThreeSeconds() {
        assertEquals(16.dp, TrafficWaveSpeed)
        assertEquals(16f, TrafficWaveSpeed.value, 0f)
        assertEquals(TrafficWavelength.value / 3f, TrafficWaveSpeed.value, 0f)
        // Speed is in dp/s, so wavelength / speed is the temporal period in seconds.
        assertEquals(3f, TrafficWavelength.value / TrafficWaveSpeed.value, 0f)
        assertEquals(1f / 3f, TrafficWaveSpeed.value / TrafficWavelength.value, 1e-6f)
    }
}
