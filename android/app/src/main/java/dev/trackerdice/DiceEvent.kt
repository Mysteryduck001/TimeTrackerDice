package dev.trackerdice

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class DiceEvent(
    val sequence: Long,
    val face: Int,
    val timestampMillis: Long,
    val faceName: String? = null,
)

internal object DiceEventDecoder {
    fun decode(payload: ByteArray, receivedAtMillis: Long): DiceEvent? {
        if (payload.size != 9) return null

        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val sequence = Integer.toUnsignedLong(buffer.int)
        val face = buffer.get().toInt() and 0xff
        val ageSeconds = Integer.toUnsignedLong(buffer.int)
        if (face !in 1..12) return null

        return DiceEvent(sequence, face, receivedAtMillis - ageSeconds * 1_000)
    }
}

internal object BatteryLevelDecoder {
    fun decode(value: ByteArray): Int? {
        if (value.size != 1) return null
        return (value[0].toInt() and 0xff).takeIf { it in 0..100 }
    }
}
