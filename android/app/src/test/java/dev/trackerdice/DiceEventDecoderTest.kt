package dev.trackerdice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiceEventDecoderTest {
    @Test
    fun decodesLittleEndianEventAndBackdatesByItsAge() {
        val payload = byteArrayOf(
            0x04, 0x03, 0x02, 0x01,
            0x05,
            0x02, 0x00, 0x00, 0x00,
        )

        assertEquals(
            DiceEvent(sequence = 0x01020304, face = 5, timestampMillis = 98_000),
            DiceEventDecoder.decode(payload, receivedAtMillis = 100_000),
        )
    }

    @Test
    fun preservesUnsignedSequenceAndAgeValues() {
        val payload = byteArrayOf(
            0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(),
            0x0c,
            0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(),
        )

        assertEquals(
            DiceEvent(
                sequence = 4_294_967_295L,
                face = 12,
                timestampMillis = 10_000_000L - 4_294_967_295_000L,
            ),
            DiceEventDecoder.decode(payload, receivedAtMillis = 10_000_000L),
        )
    }

    @Test
    fun rejectsMalformedPayloadAndUnknownFace() {
        assertNull(DiceEventDecoder.decode(ByteArray(8), receivedAtMillis = 100_000))
        assertNull(
            DiceEventDecoder.decode(
                byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0, 0),
                receivedAtMillis = 100_000,
            ),
        )
    }

    @Test
    fun decodesBatteryPercentageAndRejectsInvalidValues() {
        assertEquals(0, BatteryLevelDecoder.decode(byteArrayOf(0)))
        assertEquals(100, BatteryLevelDecoder.decode(byteArrayOf(100)))
        assertNull(BatteryLevelDecoder.decode(byteArrayOf(101)))
        assertNull(BatteryLevelDecoder.decode(byteArrayOf()))
        assertNull(BatteryLevelDecoder.decode(byteArrayOf(50, 60)))
    }
}
