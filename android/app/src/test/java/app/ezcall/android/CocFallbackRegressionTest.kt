package app.ezcall.android

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class CocFallbackRegressionTest {
    @Test fun coCBindingMatchesIosAndSeparatesTheTwoRoles() {
        val token = ByteArray(16) { it.toByte() }
        fun expected(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertArrayEquals(expected("c228d197db9ab9f49c1c486a1b7c11d4b2f6d261446ff39d13aa543b41930283"),
            BleAudioChannel.bindingProof(token, initiator = true))
        assertArrayEquals(expected("6f824a92284240844bb89454e35d54b507301dc5e918388acc829099638ce6fc"),
            BleAudioChannel.bindingProof(token, initiator = false))
    }

    @Test fun hybridChoosesGattOnlyBeforeMediaIsPinned() {
        val preference = CallMediaPreference.HYBRID
        assertEquals(CallMedia.COC, preference.select(coc = true, gatt = true, wifi = false))
        assertEquals(CallMedia.GATT, preference.select(coc = false, gatt = true, wifi = false))
        assertEquals(CallMedia.COC, preference.select(coc = false, gatt = true, wifi = true, pinned = CallMedia.COC))
        assertEquals(CallMedia.GATT, preference.select(coc = true, gatt = true, wifi = true, pinned = CallMedia.GATT))
        assertNull(preference.select(coc = false, gatt = false, wifi = false))
        assertNull(CallMediaPreference.COC.select(coc = false, gatt = true, wifi = true))
        assertNull(CallMediaPreference.WIFI.select(coc = true, gatt = true, wifi = false))
    }

    @Test fun cocFrameUsesTwoBigEndianLengthBytesWithoutChangingTheSealedPacket() {
        val packet = ByteArray(BleAudioChannel.MAX_PACKET) { (it % 251).toByte() }
        val frame = BleAudioChannel.frame(packet)
        assertArrayEquals(byteArrayOf(2, 0), frame.copyOfRange(0, 2))
        assertArrayEquals(packet, frame.copyOfRange(2, frame.size))
        assertThrows(IllegalArgumentException::class.java) {
            BleAudioChannel.frame(ByteArray(BleAudioChannel.MIN_PACKET - 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BleAudioChannel.frame(ByteArray(BleAudioChannel.MAX_PACKET + 1))
        }
    }
}
