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
    private class Client(val grant: Grant, val death: IBinder.DeathRecipient, val limit: Int) {
        val generation = UUID.randomUUID().toString()
        var receiver = Wire.Receiver()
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
                        client.generation, status = Wire.Status.permissionDenied))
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
            if (packet.status != Wire.Status.ok) return false
            val key = Key(uid, callback)
            val admitted = synchronized(queued) {
                val count = queued[uid] ?: 0
                if (count >= 8 || queued.values.sum() >= 64) false
                else { queued[uid] = count + 1; true }
            }
            if (!admitted) {
                fault(key, packet, "overload")
                return true
            }
            val posted = worker.post {
                try {
                    receive(key, packet)
                } catch (_: Exception) {
                    retire(key)
                    fault(key, packet, "invalidInput")
                } finally {
                    release(uid)
                }
            }
            if (!posted) {
                release(uid)
                fault(key, packet, "serviceFailure")
            }
            return true
        }
    }

    private fun release(uid: Int) = synchronized(queued) {
        val left = queued.getValue(uid) - 1
        if (left == 0) queued.remove(uid) else queued[uid] = left
    }

    private fun fault(key: Key, packet: Wire.Frame, reason: String) =
        send(key, packet.copy(body = "", part = 0, deadline = SystemClock.elapsedRealtime() + 5000,
            status = Wire.Status.entries.firstOrNull { it.name == reason } ?: Wire.Status.serviceFailure))

    private fun timeout(key: Key, client: Client) {
        fault(key, Wire.Frame(Wire.Action.CLOSE, client.last, 0, client.generation), "deadline")
        retire(key)
    }

    private fun send(key: Key, frame: Wire.Frame, limit: Int = Wire.MAX_PACKET): Boolean = try {
        Wire.send(key.callback, Wire.RESULT, frame, endpoint, limit)
        true
    } catch (_: Exception) {
        android.util.Log.w("MokshaRuntime", "Renderer callback unavailable")
        false
    }

    private fun retire(key: Key) {
        val client = clients.remove(key) ?: return
        worker.removeCallbacksAndMessages(client)
        runCatching { key.callback.unlinkToDeath(client.death, 0) }
        if (client.handle.isNotEmpty()) runCatching { RendererBridge.exchange(client.handle, "", RendererBridge.clock()) }
    }

    private fun receive(key: Key, packet: Wire.Frame) {
        val now = SystemClock.elapsedRealtime()
        fun reject(reason: String) {
            retire(key)
            fault(key, packet, reason)
        }
        if (packet.deadline !in now..now + 15000) {
            val client = clients[key]
            if (packet.part == 1) return
            if (packet.part == 2 && client != null && packet.sequence <= client.last) return
            if (client != null && client.generation == packet.generation && packet.sequence > client.last) {
                client.last = packet.sequence
                client.fragment = 0
                client.receiver = Wire.Receiver()
            }
            if (!fault(key, packet, "deadline")) retire(key)
            return
        }
        val existing = clients[key]
        if (existing == null) {
            if (packet.action != Wire.Action.HELLO || packet.part != 0 || packet.generation.isNotEmpty())
                return reject("contextReplaced")
            if (clients.size >= 16 || clients.keys.count { it.uid == key.uid } >= 4) return reject("overload")
            val selected = Wire.negotiate(packet.body) ?: return reject("incompatible")
            val grant = Grant(Installation.resolve(packageManager, key.uid), selected.nonce, selected.manifest)
            if (!grants.allowed(grant)) return reject("permissionDenied")
            val death = IBinder.DeathRecipient { worker.post { retire(key) } }
            key.callback.linkToDeath(death, 0)
            val client = Client(grant, death, selected.limit)
            clients[key] = client
            client.last = packet.sequence
            worker.postAtTime({
                if (clients[key] === client && client.handle.isEmpty()) timeout(key, client)
            }, client, SystemClock.uptimeMillis() + 15000)
            if (!send(key, packet.copy(generation = client.generation,
                    body = selected.reply))) retire(key)
            return
        }
        if (existing.generation != packet.generation) return reject("contextReplaced")
        // Each transaction has its own queue admission. An orphan second half
        // follows a refused or expired first half and must never run alone.
        if (packet.part == 2 && existing.fragment != packet.sequence) return
        if (packet.sequence <= existing.last) return reject("contextReplaced")
        if (existing.fragment != 0L && packet.part != 2) {
            if (packet.sequence <= existing.fragment) return reject("contextReplaced")
            existing.fragment = 0
            existing.receiver = Wire.Receiver()
            worker.removeCallbacksAndMessages(existing)
        }
        val frame = existing.receiver.accept(packet, now)
        if (frame == null) {
            existing.fragment = packet.sequence
            worker.postAtTime({
                if (clients[key] === existing && existing.fragment == packet.sequence) {
                    existing.last = packet.sequence
                    existing.fragment = 0
                    existing.receiver = Wire.Receiver()
                    if (!fault(key, packet, "deadline")) retire(key)
                }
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
                if (!handle.matches(Regex("[0-9a-f]{32}"))) return reject(org.json.JSONObject(handle).optString("transportError", "serviceFailure"))
                existing.handle = handle
                existing.slot = frame.body
                "ready"
            }
            Wire.Action.REQUEST -> {
                require(frame.body.isNotEmpty() && frame.context.isEmpty())
                RendererBridge.exchange(existing.handle, frame.body, RendererBridge.clock())
            }
            Wire.Action.BROWSER -> RendererBridge.observe(existing.handle, frame.context, frame.body)
            Wire.Action.CLOSE -> { retire(key); "closed" }
            Wire.Action.HELLO -> return reject("conflict")
        }
        if (!grants.allowed(existing.grant)) return reject("permissionDenied")
        // Stale requests can fail while the owner is still valid. Only Rust knows
        // whether the endpoint survived the transition.
        val detached = frame.action != Wire.Action.CLOSE && RendererBridge.attached(existing.handle) == 0
        if (detached) retire(key)
        // Execution may have changed state. Give its reply a separate delivery budget.
        if (!send(key, frame.copy(body = result, deadline = SystemClock.elapsedRealtime() + 5000), existing.limit)) retire(key)
        else if (detached) fault(key, frame.copy(action = Wire.Action.CLOSE), "contextReplaced")
    }

    override fun onBind(intent: Intent): IBinder = endpoint

    override fun onDestroy() {
        getSharedPreferences("enrolled", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(changes)
        worker.post { clients.keys.toList().forEach(::retire) }
        thread.quitSafely()
        super.onDestroy()
    }
}
