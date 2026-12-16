package com.liskovsoft.smartyoutubetv2.common.exoplayer.controller;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TvVolumeTest {
    @Test
    public void referenceLevelMatchesMeasuredTenPercent() {
        float reference = ExoPlayerController.tvOutputVolume(1f);
        assertEquals(0.1f, reference, 0f);
        assertEquals(-20.0, 20.0 * Math.log10(reference), 0.00001);
    }

    @Test
    public void everyMenuStepScalesLinearlyIncludingAboveOneHundredPercent() {
        for (int percent = 0; percent <= 300; percent += 5) {
            assertEquals(percent / 1000f, ExoPlayerController.tvOutputVolume(percent / 100f), 0.000001f);
        }
        assertEquals(0f, ExoPlayerController.tvOutputVolume(-1f), 0f);
        assertEquals(0.3f, ExoPlayerController.tvOutputVolume(4f), 0f);
    }
}
