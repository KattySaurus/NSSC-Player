package com.ssc.transmitter

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDspTest {
    @Test fun offPresetIsExactBypass() {
        val input = floatArrayOf(0.25f, -0.5f, 0.75f, -0.125f)
        val output = input.copyOf()
        AudioDspProcessor(AudioDspPresets.find("off"), 48000).process(output, 48000)
        assertArrayEquals(input, output, 0f)
    }

    @Test fun widePresetIncreasesSideEnergy() {
        val input = floatArrayOf(0.5f, -0.5f)
        AudioDspProcessor(AudioDspPresets.find("wide"), 48000).process(input, 48000)
        assertTrue(kotlin.math.abs(input[0]) > 0.5f)
        assertTrue(kotlin.math.abs(input[1]) > 0.5f)
    }

    @Test fun crossfeedAddsFilteredOppositeChannelSignal() {
        val input = FloatArray(64)
        input[0] = 0.8f
        AudioDspProcessor(AudioDspPresets.find("crossfeed"), 48000).process(input, 48000)
        assertTrue(input[1] > 0f)
    }
}
