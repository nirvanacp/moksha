package computer.nirvana.moksha.ipc

import android.os.IBinder
import android.os.Parcel
import computer.nirvana.moksha.contracts.Versions

/** No Bundle, Serializable or caller-defined Parcelable crosses the service boundary. */
object Wire {
    const val DESCRIPTOR = "computer.nirvana.moksha.runtime.Renderer"
    const val CALL = IBinder.FIRST_CALL_TRANSACTION
    const val RESULT = CALL + 1
    const val MAX_PACKET = 63 * 1024
    const val MAX_BODY = 60 * 1024
    const val VERSION = Versions.SDK_CONTRACT

    enum class Status { ok, invalidInput, overload, permissionDenied, deadline, contextReplaced, incompatible, conflict, serviceFailure }
    enum class Action { HELLO, OPEN, REQUEST, BROWSER, CANCEL, CLOSE }
    data class Frame(
        val action: Action,
        val sequence: Long,
        val deadline: Long,
        val generation: String = "",
        val context: String = "",
        val body: String = "",
        val part: Int = 0,
        val status: Status = Status.ok,
    )

    private fun Parcel.put(value: String, limit: Int) {
        require(value.length <= limit)
        val bytes = value.toByteArray()
        require(bytes.size <= limit)
        writeByteArray(bytes)
    }

    private fun Parcel.take(limit: Int): String {
        val start = dataPosition()
        require(dataAvail() >= 4)
        val length = readInt()
        require(length in 0..minOf(limit, dataAvail()))
        setDataPosition(start)
        val bytes = ByteArray(length)
        readByteArray(bytes)
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    fun encode(parcel: Parcel, frame: Frame, owner: IBinder) = with(parcel) {
        writeInterfaceToken(DESCRIPTOR)
        writeStrongBinder(owner)
        writeInt(frame.action.ordinal)
        writeLong(frame.sequence)
        writeLong(frame.deadline)
        writeInt(frame.part)
        writeInt(frame.status.ordinal)
        put(frame.generation, 64)
        put(frame.context, 256)
        put(frame.body, MAX_BODY)
        require(dataSize() <= MAX_PACKET)
    }

    fun decode(parcel: Parcel): Pair<IBinder, Frame> = with(parcel) {
        require(dataSize() in 1..MAX_PACKET && !hasFileDescriptors())
        enforceInterface(DESCRIPTOR)
        val owner = requireNotNull(readStrongBinder())
        require(dataAvail() >= 40)
        val action = Action.entries[readInt()]
        val sequence = readLong()
        val deadline = readLong()
        val flag = readInt()
        require(flag in 0..2)
        val status = Status.entries[readInt()]
        val frame = Frame(action, sequence, deadline, take(64), take(256), take(MAX_BODY), flag, status)
        require(dataAvail() == 0 && frame.sequence > 0)
        owner to frame
    }

    // The contract caps messages at 64 KiB. Two ordered transactions cover the
    // entire range without leaving a pipe open or blocking a worker on a peer.
    fun packets(frame: Frame): List<Frame> {
        require(frame.part == 0 && frame.body.length <= Versions.MAX_BYTES)
        val size = frame.body.encodeToByteArray(throwOnInvalidSequence = true).size
        require(size <= Versions.MAX_BYTES)
        if (size <= MAX_BODY) return listOf(frame)
        var split = frame.body.length / 2
        if (frame.body[split].isLowSurrogate()) split--
        return listOf(frame.copy(body = frame.body.substring(0, split), part = 1),
            frame.copy(body = frame.body.substring(split), part = 2))
    }

    /** One per caller and callback binder. A new sequence discards an abandoned half. */
    class Receiver {
        private var pending: Frame? = null
        fun accept(frame: Frame, now: Long): Frame? {
            val first = pending
            pending = null
            require(frame.deadline >= now && frame.deadline - now <= 15000)
            if (frame.part == 1) {
                require(first == null || first.sequence != frame.sequence)
                pending = frame
                return null
            }
            if (frame.part == 0) return frame
            require(first != null && first.copy(body = "", part = 2) == frame.copy(body = ""))
            val body = first.body + frame.body
            require(body.toByteArray().size <= Versions.MAX_BYTES)
            return frame.copy(body = body, part = 0)
        }
    }

    fun send(target: IBinder, code: Int, message: Frame, owner: IBinder) {
        for (frame in packets(message)) sendPacket(target, code, frame, owner)
    }

    private fun sendPacket(target: IBinder, code: Int, frame: Frame, owner: IBinder) {
        val parcel = Parcel.obtain()
        try {
            encode(parcel, frame, owner)
            check(target.transact(code, parcel, null, IBinder.FLAG_ONEWAY))
        } finally {
            parcel.recycle()
        }
    }
}
