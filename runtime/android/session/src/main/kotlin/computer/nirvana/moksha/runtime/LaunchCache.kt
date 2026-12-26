package computer.nirvana.moksha.runtime

import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A query describes an approved projection. Only explicitly classified display
 * scalars can be retained. Unknown fields, form state and handles are omitted. */
internal class LaunchQuery(
    val id: String,
    val schema: String,
    val privateRows: Boolean,
    fields: Set<String>,
) {
    val fields = fields.toSet()
    init { require(id.isNotBlank() && schema.isNotBlank() && fields.isNotEmpty()) }
}

internal class LaunchCache(
    context: Context,
    applet: String,
    private val gate: OwnerGate,
    private val now: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val boot: Int = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1),
) : Closeable {
    companion object {
        private const val DAY = 86_400_000L
        private const val MAX_QUERY = 256 * 1024
        private const val MAX_APPLET = 8 * 1024 * 1024
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALGORITHM = "AES/GCM/NoPadding"
        private fun digest(vararg fields: Any): String {
            val bytes = JSONArray(fields.toList()).toString().toByteArray()
            return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes),
                Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
        }
        /** The key goes last. Rows left behind by a failure stay unreadable without it. */
        fun erase(context: Context, applet: String, profile: String): Boolean {
            worker()
            val owner = digest(applet, profile)
            val file = File(context.noBackupFilesDir, "launch-${digest(applet)}.db")
            if (file.exists()) SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                val made = DatabaseUtils.longForQuery(db,
                    "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='snapshots'", null) > 0
                db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
                if (made) db.delete("snapshots", "profile=?", arrayOf(owner))
            }
            KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry("moksha.launch.$owner")
            return true
        }
        private fun worker() = check(Looper.myLooper() != Looper.getMainLooper())
    }

    private val app = digest(applet)
    private val profile = digest(applet, gate.profile)
    internal val alias = "moksha.launch.$profile"
    internal val fileName = "launch-$app.db"
    private val db: SQLiteDatabase

    init {
        worker()
        val path = File(context.noBackupFilesDir, fileName)
        db = SQLiteDatabase.openOrCreateDatabase(path, null)
        db.execSQL("""CREATE TABLE IF NOT EXISTS snapshots(
            id TEXT PRIMARY KEY, profile TEXT NOT NULL, privateRow INTEGER NOT NULL,
            saved INTEGER NOT NULL, expires INTEGER NOT NULL, tick INTEGER NOT NULL,
            boot INTEGER NOT NULL, used INTEGER NOT NULL, payload BLOB NOT NULL)""")
        db.rawQuery("PRAGMA secure_delete=ON", null).use { check(it.moveToFirst() && it.getInt(0) == 1) }
        prune()
    }

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return generator.generateKey()
    }

    // Two accounts can share a profile, such as two channels. Each keeps its own rows.
    private fun slot(q: LaunchQuery, proof: OwnerGate.Proof?) =
        digest(profile, q.id, q.schema, q.privateRows, q.fields.sorted(), proof?.owner.orEmpty())
    private fun aad(id: String, saved: Long, expiry: Long, tick: Long, owner: String) =
        JSONArray(listOf(id, profile, saved, expiry, tick, boot, owner)).toString().toByteArray()

    private fun authorized(q: LaunchQuery, proof: OwnerGate.Proof?) =
        if (q.privateRows) gate.accepts(proof) else proof == null

    fun prune() {
        worker()
        val wall = now()
        val tick = elapsed()
        db.execSQL("""DELETE FROM snapshots WHERE boot != ? OR saved > ? OR expires <= ? OR tick > ?
            OR ? - tick >= expires - saved OR ABS((? - saved) - (? - tick)) > 60000""",
            arrayOf<Any>(boot, wall, wall, tick, tick, wall, tick))
    }

    fun revoke() {
        worker()
        db.delete("snapshots", "profile=? AND privateRow=1", arrayOf(profile))
    }

    /** Invoked on the serialized cache worker. Recheck the proof immediately before committing. */
    fun save(q: LaunchQuery, proof: OwnerGate.Proof?, revision: String, rows: JSONArray, anchor: String?): Boolean {
        worker()
        if (boot < 0 || !authorized(q, proof) || !revision.matches(Regex("0|[1-9][0-9]{0,19}")) || (anchor?.length ?: 0) > 256) return false
        val saved = now()
        val tick = elapsed()
        val expiry = saved + if (q.privateRows) 3 * DAY else DAY
        val batch = JSONArray()
        val document = JSONObject().put("revision", revision).put("rows", batch).put("anchor", anchor)
        var remaining = MAX_QUERY - document.toString().toByteArray().size - 128
        for (index in 0 until minOf(rows.length(), 32)) {
            val source = rows.getJSONObject(index)
            val fields = JSONObject()
            for (name in q.fields) {
                val value = source.opt(name) ?: continue
                if (value is String || value is Boolean || value is Number || value === JSONObject.NULL) {
                    fields.put(name, value)
                }
            }
            val cost = fields.toString().toByteArray().size + 1
            if (cost > remaining) break
            remaining -= cost
            batch.put(fields)
        }
        document.put("truncated", batch.length() < rows.length()).put("next", batch.length())
        val plain = document.toString().toByteArray()
        if (plain.size > MAX_QUERY || batch.length() == 0 && rows.length() > 0) return false
        val id = slot(q, proof)
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(aad(id, saved, expiry, tick, proof?.owner.orEmpty()))
        val payload = cipher.iv + cipher.doFinal(plain)
        db.beginTransaction()
        try {
            prune()
            if (!authorized(q, proof)) return false
            db.execSQL("""INSERT OR REPLACE INTO snapshots VALUES(?,?,?,?,?,?,?,
                (SELECT COALESCE(MAX(used),0)+1 FROM snapshots),?)""",
                arrayOf(id, profile, if (q.privateRows) 1 else 0, saved, expiry, tick, boot, payload))
            var total = android.database.DatabaseUtils.longForQuery(db,
                "SELECT COALESCE(SUM(length(payload)),0) FROM snapshots", null)
            while (total > MAX_APPLET) {
                db.rawQuery("SELECT id,length(payload) FROM snapshots ORDER BY used LIMIT 1", null).use {
                    check(it.moveToFirst())
                    total -= it.getLong(1)
                    db.delete("snapshots", "id=?", arrayOf(it.getString(0)))
                }
            }
            if (!authorized(q, proof)) return false
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    fun read(q: LaunchQuery, proof: OwnerGate.Proof?): JSONObject? {
        worker()
        prune()
        if (boot < 0 || !authorized(q, proof)) return null
        val id = slot(q, proof)
        val result = db.rawQuery("""SELECT saved,expires,tick,payload FROM snapshots
            WHERE id=? AND profile=? AND privateRow=? AND length(payload)<=?""",
            arrayOf(id, profile, if (q.privateRows) "1" else "0", (MAX_QUERY + 28).toString())).use {
            if (!it.moveToFirst()) return null
            val saved = it.getLong(0)
            val expiry = it.getLong(1)
            val tick = it.getLong(2)
            val sealed = it.getBlob(3)
            try {
                val cipher = Cipher.getInstance(ALGORITHM)
                val key = checkNotNull(key(false))
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
                cipher.updateAAD(aad(id, saved, expiry, tick, proof?.owner.orEmpty()))
                JSONObject(String(cipher.doFinal(sealed, 12, sealed.size - 12), Charsets.UTF_8))
                    .put("saved", saved).put("expires", expiry)
            } catch (_: Exception) {
                null
            }
        }
        if (result == null) {
            db.delete("snapshots", "id=?", arrayOf(id))
            return null
        }
        if (!authorized(q, proof) || now() >= result.getLong("expires")) return null
        db.execSQL("UPDATE snapshots SET used=(SELECT MAX(used)+1 FROM snapshots) WHERE id=?", arrayOf(id))
        return result
    }

    override fun close() = db.close()
}
