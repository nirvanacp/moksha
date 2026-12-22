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
    // A full 64 KiB message needs two 32 KiB halves, UTF-8 slack and the envelope.
    const val MIN_PACKET = 36 * 1024
    // Binder is independently upgradeable from the applet SDK and page wire.
    const val MIN_VERSION = 1
    const val VERSION = 1
    private val required = setOf("request", "browser", "close")
    private val optional = emptySet<String>()
    private val offered = required + optional
    fun hello(nonce: String, hash: String) = "$MIN_VERSION|$VERSION|$MAX_PACKET|${offered.joinToString(",")}|$nonce|$hash"

    data class Selection(val nonce: String, val manifest: String, val reply: String, val limit: Int)

    fun negotiate(hello: String): Selection? {
        if (hello.length > 512) return null
        val fields = hello.split('|', limit = 7)
        if (fields.size != 6) return null
        val minimum = fields[0].toIntOrNull() ?: return null
        val maximum = fields[1].toIntOrNull() ?: return null
        val limit = fields[2].toIntOrNull() ?: return null
        val selected = minOf(maximum, VERSION)
        if (minimum < 1 || selected < maxOf(minimum, MIN_VERSION) || limit < MIN_PACKET) return null
        val features = offered.intersect(fields[3].split(',').toSet())
        if (!features.containsAll(required)) return null
        val agreed = minOf(limit, MAX_PACKET)
        return Selection(fields[4], fields[5], "$selected|$agreed|${features.joinToString(",")}", agreed)
    }

    fun compatible(reply: String): Boolean {
        if (reply.length > 512) return false
        val fields = reply.split('|', limit = 4)
        if (fields.size != 3) return false
        val selected = fields[0].toIntOrNull() ?: return false
        return selected in MIN_VERSION..VERSION && (fields[1].toIntOrNull() ?: 0) >= MIN_PACKET &&
            fields[2].split(',').containsAll(required)
    }

    enum class Status(val code: Int) { ok(0), invalidInput(1), overload(2), permissionDenied(3), deadline(4), contextReplaced(5), incompatible(6), conflict(7), serviceFailure(8) }
    enum class Action(val code: Int) { HELLO(0), OPEN(1), REQUEST(2), BROWSER(3), CLOSE(5) }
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
        writeInt(frame.action.code)
        writeLong(frame.sequence)
        writeLong(frame.deadline)
        writeInt(frame.part)
        writeInt(frame.status.code)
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
        val action = readInt().let { code -> Action.entries.first { it.code == code } }
        val sequence = readLong()
        val deadline = readLong()
        val flag = readInt()
        require(flag in 0..2)
        val status = readInt().let { code -> Status.entries.first { it.code == code } }
        val frame = Frame(action, sequence, deadline, take(64), take(256), take(MAX_BODY), flag, status)
        require(dataAvail() == 0 && frame.sequence > 0)
        owner to frame
    }

    // The contract caps messages at 64 KiB. Two ordered transactions cover the
    // entire range without leaving a pipe open or blocking a worker on a peer.
    fun packets(frame: Frame, limit: Int = MAX_PACKET): List<Frame> {
        require(limit in MIN_PACKET..MAX_PACKET)
        require(frame.part == 0 && frame.body.length <= Versions.MAX_BYTES)
        val bytes = frame.body.encodeToByteArray(throwOnInvalidSequence = true)
        require(bytes.size <= Versions.MAX_BYTES)
        if (bytes.size <= limit - (MAX_PACKET - MAX_BODY)) return listOf(frame)
        var split = bytes.size / 2
        while (bytes[split].toInt() and 0xc0 == 0x80) split--
        return listOf(frame.copy(body = bytes.decodeToString(0, split), part = 1),
            frame.copy(body = bytes.decodeToString(split), part = 2))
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

    fun send(target: IBinder, code: Int, message: Frame, owner: IBinder, limit: Int = MAX_PACKET) {
        for (frame in packets(message, limit)) sendPacket(target, code, frame, owner, limit)
    }

    private fun sendPacket(target: IBinder, code: Int, frame: Frame, owner: IBinder, limit: Int) {
        val parcel = Parcel.obtain()
        try {
            encode(parcel, frame, owner)
            require(parcel.dataSize() <= limit)
            check(target.transact(code, parcel, null, IBinder.FLAG_ONEWAY))
        } finally {
            parcel.recycle()
        }
    }
}
