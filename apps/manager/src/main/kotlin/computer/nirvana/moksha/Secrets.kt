package computer.nirvana.moksha

import android.R
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.util.AtomicFile
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Arrays
import java.util.function.Consumer
import java.util.function.IntPredicate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One authenticated envelope per applet, account and provider. Rebinding replaces all its keys.  */
internal class Secrets(
    context: Context,
    private val id: String,
    account: String?,
    provider: String?
) {
    private val binding: String
    private val file: AtomicFile
    val values: JSONObject

    init {
        binding = id + "/" + account + "/" + provider
        file = AtomicFile(File(context.getNoBackupFilesDir(), "keys/" + binding))
        if (!file.getBaseFile().exists()) {
            values = JSONObject()
        } else {
            val data = file.readFully()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
            cipher.updateAAD(binding.toByteArray(StandardCharsets.UTF_8))
            values =
                JSONObject(String(cipher.doFinal(data, 12, data.size - 12), StandardCharsets.UTF_8))
            Arrays.fill(data, 0.toByte())
        }
    }

    @Throws(Exception::class)
    private fun key(): SecretKey? {
        val alias = "provider-" + id
        val store: KeyStore = store()
        if (store.containsAlias(alias)) return store.getKey(alias, null) as SecretKey?
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        )
        return generator.generateKey()
    }

    @Throws(Exception::class)
    private fun commit() {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(binding.toByteArray(StandardCharsets.UTF_8))
        val encrypted = cipher.doFinal(values.toString().toByteArray(StandardCharsets.UTF_8))
        val stream = file.startWrite()
        try {
            stream.write(cipher.getIV())
            stream.write(encrypted)
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    companion object {
        @Throws(Exception::class)
        private fun store(): KeyStore {
            val store = KeyStore.getInstance("AndroidKeyStore")
            store.load(null)
            return store
        }

        @Synchronized
        fun erase(context: Context, id: String?) {
            try {
                store().deleteEntry("provider-" + id)
            } catch (ignored: Exception) {
            }
            delete(File(context.getNoBackupFilesDir(), "keys/" + id))
        }

        private fun delete(file: File) {
            val children = file.listFiles()
            if (children != null) for (child in children) delete(child)
            file.delete()
        }

        private fun failure(token: Long): JSONObject {
            return UserActions.done(
                token,
                "STORAGE_FAILURE",
                "Secret storage unavailable",
                null
            )
        }

        @Synchronized
        fun info(context: Context, command: JSONObject): JSONObject {
            val token = command.optLong("token")
            try {
                val record = Secrets(
                    context,
                    command.getString("appletId"),
                    command.getString("account"),
                    command.getString("outbound")
                )
                val field = "key:" + command.getString("name")
                val delete = command.getBoolean("delete")
                var present = record.values.has(field)
                if (delete && present) {
                    Outbound.invalidate(
                        command.getString("appletId"),
                        command.getString("account"),
                        command.getString("outbound")
                    )
                    record.values.remove(field)
                    record.commit()
                } else if (!command.isNull("origin")) {
                    present =
                        present and (command.getString("origin") == record.values.optString("origin"))
                }
                return UserActions.done(
                    token,
                    null,
                    null,
                    JSONObject().put(if (delete) "deleted" else "present", present)
                )
            } catch (ignored: Exception) {
                return failure(token)
            }
        }

        @Synchronized
        private fun save(
            context: Context,
            id: String,
            action: JSONObject,
            token: Long,
            value: String?
        ): JSONObject {
            try {
                val record =
                    Secrets(context, id, action.getString("account"), action.getString("outbound"))
                Outbound.invalidate(
                    id,
                    action.getString("account"),
                    action.getString("outbound")
                )
                val origin = action.getString("origin")
                if (origin != record.values.optString("origin")) {
                    val fields = record.values.keys()
                    while (fields.hasNext()) {
                        fields.next()
                        fields.remove()
                    }
                    record.values.put("origin", origin)
                }
                if (value != null) record.values.put("key:" + action.getString("name"), value)
                record.commit()
                return UserActions.done(
                    token,
                    null,
                    null,
                    JSONObject().put("status", "saved")
                )
            } catch (ignored: Exception) {
                return failure(token)
            }
        }

        fun prompt(
            activity: Activity,
            id: String,
            action: JSONObject,
            token: Long,
            answer: Consumer<JSONObject?>
        ): AlertDialog {
            val entry = !action.isNull("name")
            val input = EditText(activity)
            input.setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS)
            input.setSaveEnabled(false)
            input.setHint("Provider key")
            val builder = AlertDialog.Builder(activity)
                .setTitle(if (entry) "Save provider key" else "Confirm destination")
                .setMessage(
                    action.optString("applet") + " (" + id + ")\n" + action.optString("label") + "\nSend to\n" + action.optString(
                        "origin"
                    )
                )
                .setPositiveButton(if (entry) "Save" else "Confirm", null)
                .setNegativeButton(
                    "Cancel",
                    DialogInterface.OnClickListener { dialog: DialogInterface?, which: Int -> dialog!!.cancel() })
            if (entry) builder.setView(input).setNeutralButton("Paste", null)
            val dialog = builder.create()
            dialog.getWindow()!!.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.setOnCancelListener(DialogInterface.OnCancelListener { d: DialogInterface? ->
                input.setText("")
                answer.accept(
                    UserActions.done(
                        token,
                        null,
                        null,
                        UserActions.`object`("status", "cancelled")
                    )
                )
            })
            dialog.setOnDismissListener(DialogInterface.OnDismissListener { d: DialogInterface? ->
                dialog.setOnCancelListener(
                    null
                )
            })
            dialog.show()
            if (entry) dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(View.OnClickListener { v: View? ->
                    input.onTextContextMenuItem(
                        R.id.pasteAsPlainText
                    )
                })
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(View.OnClickListener { v: View? ->
                    val value = if (entry) input.getText().toString() else null
                    if (entry && (value!!.isEmpty() || value.toByteArray(StandardCharsets.UTF_8).size > 512 || value.chars()
                            .anyMatch(IntPredicate { c: Int -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029 }))
                    ) {
                        input.setError("Enter 1 to 512 bytes without control characters")
                        return@OnClickListener
                    }
                    input.setText("")
                    dialog.dismiss()
                    UserActions.IO.execute(Runnable {
                        answer.accept(
                            save(
                                activity.getApplicationContext(),
                                id,
                                action,
                                token,
                                value
                            )
                        )
                    })
                })
            return dialog
        }
    }
}
