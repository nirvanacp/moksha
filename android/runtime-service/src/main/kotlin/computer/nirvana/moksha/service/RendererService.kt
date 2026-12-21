package computer.nirvana.moksha.service

import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.os.*
import computer.nirvana.moksha.ipc.Wire
import computer.nirvana.moksha.runtime.RendererBridge
import java.util.UUID

/** Renderer handles never cross Binder. Rust owns a thread-local registry, so every
 * allocation, observation and retirement runs on the same serial worker. */
class RendererService : Service() {
    private val thread = HandlerThread("MokshaRenderer")
    private lateinit var worker: Handler
    private lateinit var grants: Grants
    private val queued = mutableMapOf<Int, Int>()
    private val clients = mutableMapOf<Key, Client>()
    private data class Key(val uid: Int, val callback: IBinder)
    private class Client(val grant: Grant, val death: IBinder.DeathRecipient) {
        val generation = UUID.randomUUID().toString()
        val receiver = Wire.Receiver()
        var last = 0L
        var handle = ""
        var slot = ""
        var fragment = 0L
    }

    private val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        worker.post {
            clients.toMap().forEach { (key, client) ->
                if (!grants.allowed(client.grant)) {
                    send(key, Wire.Frame(Wire.Action.CLOSE, client.last, SystemClock.elapsedRealtime() + 5000,
                        client.generation, body = "permissionDenied"))
                    retire(key)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        thread.start()
        worker = Handler(thread.looper)
        grants = Grants(this)
        getSharedPreferences("enrolled", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(changes)
    }

    private val endpoint = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != Wire.CALL || flags and FLAG_ONEWAY == 0) return false
            val uid = getCallingUid()
            val (callback, packet) = try { Wire.decode(data) } catch (_: Exception) { return false }
            val key = Key(uid, callback)
            val admitted = synchronized(queued) {
                val count = queued[uid] ?: 0
                if (count >= 8 || queued.values.sum() >= 64) false
                else { queued[uid] = count + 1; true }
            }
            if (!admitted) {
                send(key, packet.copy(body = "overload", part = 0))
                return true
            }
            worker.post {
                try {
                    receive(key, packet)
                } catch (_: Exception) {
                    retire(key)
                    send(key, packet.copy(body = "invalidInput", part = 0))
                } finally {
                    synchronized(queued) {
                        val left = queued.getValue(uid) - 1
                        if (left == 0) queued.remove(uid) else queued[uid] = left
                    }
                }
            }
            return true
        }
    }

    private fun send(key: Key, frame: Wire.Frame): Boolean = try {
        Wire.send(key.callback, Wire.RESULT, frame, endpoint)
        true
    } catch (_: Exception) { false }

    private fun retire(key: Key) {
        val client = clients.remove(key) ?: return
        worker.removeCallbacksAndMessages(client)
        runCatching { key.callback.unlinkToDeath(client.death, 0) }
        if (client.handle.isNotEmpty()) RendererBridge.exchange(client.handle, "", RendererBridge.clock())
    }

    private fun receive(key: Key, packet: Wire.Frame) {
        val now = SystemClock.elapsedRealtime()
        fun reject(reason: String) {
            retire(key)
            send(key, packet.copy(body = reason, part = 0))
        }
        if (packet.deadline !in now..now + 15000) return reject("deadline")
        val existing = clients[key]
        if (existing == null) {
            if (packet.action != Wire.Action.HELLO || packet.part != 0 || packet.generation.isNotEmpty())
                return reject("contextReplaced")
            if (clients.size >= 32 || clients.keys.count { it.uid == key.uid } >= 4) return reject("overload")
            val fields = packet.body.split('|', limit = 4)
            if (fields.size != 3 || fields[0] != Wire.VERSION.toString()) return reject("incompatible")
            val grant = Grant(Installation.resolve(packageManager, key.uid), fields[1], fields[2])
            if (!grants.allowed(grant)) return reject("permissionDenied")
            val death = IBinder.DeathRecipient { worker.post { retire(key) } }
            key.callback.linkToDeath(death, 0)
            val client = Client(grant, death)
            clients[key] = client
            client.last = packet.sequence
            worker.postAtTime({
                if (clients[key] === client && client.handle.isEmpty()) retire(key)
            }, client, SystemClock.uptimeMillis() + 15000)
            if (!send(key, packet.copy(generation = client.generation,
                    body = "${Wire.VERSION}|${Wire.MAX_PACKET}|request,browser,cancel,close"))) retire(key)
            return
        }
        if (existing.generation != packet.generation || packet.sequence <= existing.last ||
            (existing.fragment != 0L && packet.part != 2))
            return reject("contextReplaced")
        val frame = existing.receiver.accept(packet, now)
        if (frame == null) {
            existing.fragment = packet.sequence
            worker.postAtTime({
                if (clients[key] === existing && existing.fragment == packet.sequence) retire(key)
            }, existing, SystemClock.uptimeMillis() + (packet.deadline - now))
            return
        }
        existing.fragment = 0L
        worker.removeCallbacksAndMessages(existing)
        existing.last = frame.sequence
        if (!grants.allowed(existing.grant) ||
            Installation.resolve(packageManager, key.uid) != existing.grant.owner) return reject("permissionDenied")
        if (frame.action != Wire.Action.OPEN && existing.handle.isEmpty()) return reject("contextReplaced")
        val result = when (frame.action) {
            Wire.Action.OPEN -> {
                require(existing.handle.isEmpty() && frame.body.matches(Regex("[a-zA-Z0-9_.-]{1,80}")))
                if (clients.any { (other, client) -> other.uid == key.uid && client.slot == frame.body })
                    return reject("conflict")
                val config = existing.grant.configuration(this).decodeToString(throwOnInvalidSequence = true)
                val handle = RendererBridge.exchange("", config, RendererBridge.clock())
                require(handle.matches(Regex("[0-9a-f]{32}")))
                existing.handle = handle
                existing.slot = frame.body
                "ready"
            }
            Wire.Action.REQUEST, Wire.Action.CANCEL -> {
                require(frame.body.isNotEmpty() && frame.context.isEmpty())
                RendererBridge.exchange(existing.handle, frame.body, RendererBridge.clock())
            }
            Wire.Action.BROWSER -> RendererBridge.observe(existing.handle, frame.context, frame.body)
            Wire.Action.CLOSE -> { retire(key); "closed" }
            Wire.Action.HELLO -> return reject("conflict")
        }
        if (!grants.allowed(existing.grant)) return reject("permissionDenied")
        if (SystemClock.elapsedRealtime() > frame.deadline) return reject("deadline")
        if (!send(key, frame.copy(body = result))) retire(key)
    }

    override fun onBind(intent: Intent): IBinder = endpoint

    override fun onDestroy() {
        getSharedPreferences("enrolled", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(changes)
        worker.post { clients.keys.toList().forEach(::retire) }
        thread.quitSafely()
        super.onDestroy()
    }
}
