package app.ezcall.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAudioCalibrationTest {
    private val first = CallAudioCalibration.Route(true, CallMedia.GATT)
    private val second = CallAudioCalibration.Route(false, CallMedia.WIFI)

    @Test fun savesOnlyWhenTheCurrentCandidateHasEarlyAndLatePlaybackAndOutgoingVoice() {
        val test = CallAudioCalibration()
        test.arm()
        test.bind("call", listOf(first, second))
        test.active("call", 1_000)
        assertFalse(test.played("wrong-call", 7_000))
        assertFalse(test.played("call", 4_999))
        assertFalse(test.played("call", 5_000))
        test.speak("call")
        assertFalse(test.reached("call", 12_999))
        assertFalse(test.reached("call", 13_000))
        assertNull(test.confirm())
        assertTrue(test.played("call", 14_000))
        assertEquals(first, test.confirm())
        assertEquals(CallAudioCalibration.Phase.PASSED, test.phase)
        assertNull(test.callId)
    }

    @Test fun earlyAudioAloneDoesNotCarryOverToTheNextPath() {
        val test = CallAudioCalibration()
        test.arm()
        test.bind("call", listOf(first, first, second))
        test.active("call", 0)
        test.played("call", 5_000)
        test.advance()
        assertEquals(second, test.route)
        test.active("call", 40_000)
        test.speak("call")
        assertFalse(test.played("call", 53_000))
        assertFalse(test.reached("call", 54_000))
        assertNull(test.confirm())
        test.advance()
        assertEquals(CallAudioCalibration.Phase.FAILED, test.phase)
        assertNull(test.route)
    }

    @Test fun unsupportedRedirectIsOmittedAndEachTransportRoundTripsInTheStoredProfile() {
        val media = listOf(CallMedia.COC, CallMedia.GATT, CallMedia.WIFI)
        assertEquals(media.map { CallAudioCalibration.Route(true, it) },
            CallAudioCalibration.candidates(media, normalFirst = false, redirect = false))
        val routes = CallAudioCalibration.candidates(media, normalFirst = false, redirect = true)
        assertEquals(6, routes.size)
        assertEquals(CallAudioCalibration.Route(false, CallMedia.COC), routes.first())
        routes.forEach { assertEquals(it, CallAudioCalibration.decode(it.encode())) }
        assertNull(CallAudioCalibration.decode("redirect|unknown"))
    }

    @Test fun unavailableTelephonyAudioStopsThisTestAndAllowsAUserRetry() {
        val test = CallAudioCalibration()
        test.arm()
        test.bind("call", listOf(first, second))
        test.fail("call", audioUnavailable = true)
        assertEquals(CallAudioCalibration.Phase.AUDIO_UNAVAILABLE, test.phase)
        assertNull(test.route)
        assertFalse(test.running)
        test.arm()
        test.bind("next-call", listOf(first, second))
        assertEquals(first, test.route)
    }
}
