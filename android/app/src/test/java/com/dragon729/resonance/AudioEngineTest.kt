package com.dragon729.resonance

import org.junit.Test

class AudioEngineTest {
    @Test fun binauralChannelsDifferByBeat() { AudioChecks.binauralLeftRightDifferByBeat() }
    @Test fun specExample200And220() { AudioChecks.spec200to220() }
    @Test fun monauralSameInBothEars() { AudioChecks.monauralIsSameInBothEars() }
    @Test fun isochronicPulseRate() { AudioChecks.isochronicPulsesAtBeatRate() }
    @Test fun soundscapesAudibleAndUnclipped() { AudioChecks.everySoundscapeIsAudibleAndUnclipped() }
    @Test fun softClipBounded() { AudioChecks.softClipNeverExceedsOne() }
    @Test fun fftBin() { AudioChecks.fftFindsASineBin() }
    @Test fun glideNoClicks() { AudioChecks.glideAvoidsJumps() }
}
