package computer.nirvana.moksha.service

import android.os.Binder
import android.os.Parcel
import computer.nirvana.moksha.ipc.Wire
import org.junit.Assert.*
import org.junit.Test

class WireTest {
    private val token = Binder()
    private val frame = Wire.Frame(Wire.Action.REQUEST, 1, 500, "generation", "context", "body")

    private fun transfer(packet: Wire.Frame, corrupt: (Parcel) -> Unit = {}): Wire.Frame {
        val parcel = Parcel.obtain()
        try {
            Wire.encode(parcel, packet, token)
            assertTrue(parcel.dataSize() < 65536)
            corrupt(parcel)
            parcel.setDataPosition(0)
            val (owner, decoded) = Wire.decode(parcel)
            assertSame(token, owner)
            return decoded
        } finally {
            parcel.recycle()
        }
    }

    @Test fun roundTrip() {
        for (body in listOf("", "word", "x".repeat(65536), "🍃".repeat(16383) + "xx", "界".repeat(21845))) {
            val message = frame.copy(body = body)
            val receiver = Wire.Receiver()
            val delivered = Wire.packets(message).mapNotNull { receiver.accept(transfer(it), 1) }
            assertEquals(listOf(message), delivered)
        }
    }

    @Test fun rejectsMalformedMessages() {
        assertTrue(runCatching { Wire.packets(frame.copy(body = "x".repeat(65537))) }.isFailure)
        assertTrue(runCatching { transfer(frame) { it.writeInt(1) } }.isFailure)
        assertTrue(runCatching { transfer(frame) { it.setDataSize(it.dataSize() - 2) } }.isFailure)
        assertTrue(runCatching { transfer(frame) {
            it.setDataPosition(it.dataSize() - 8)
            it.writeInt(Int.MAX_VALUE)
        } }.isFailure)
        val receiver = Wire.Receiver()
        assertTrue(runCatching { receiver.accept(frame, 501) }.isFailure)
        val (first, last) = Wire.packets(frame.copy(body = "x".repeat(65536)))
        assertTrue(runCatching { receiver.accept(last, 1) }.isFailure)
        for (bad in listOf(last.copy(generation = "other"), last.copy(sequence = 2),
            last.copy(body = last.body + "x"), last.copy(action = Wire.Action.CLOSE))) {
            assertNull(receiver.accept(first, 1))
            assertTrue(runCatching { receiver.accept(bad, 1) }.isFailure)
        }
        assertEquals(frame, receiver.accept(frame, 1))
    }
}
