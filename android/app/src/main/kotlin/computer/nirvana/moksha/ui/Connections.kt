package computer.nirvana.moksha.ui

import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import computer.nirvana.moksha.R
import java.util.function.Supplier

/** Service connections of one applet: each declared service's address and token. */
class Connections(private val ui: Ui) {
    /** One service's stored connection. */
    class Status(
        val connected: Boolean, val address: String?,
        /** A label for the last failed request in this session, or null. */
        val failure: String?
    )

    /** Where connections are kept: the shell's Keystore-sealed service store. */
    interface Store {
        fun status(appletId: String?, serviceId: String?): Status

        /** Saves a connection; a blank token keeps the stored one for the same address. Returns an error or null. */
        fun save(appletId: String?, serviceId: String?, address: String?, token: String?): String?
        fun disconnect(appletId: String?, serviceId: String?)
    }

    /** The services whose form is open, by "applet/service". */
    private val editing: MutableMap<String?, String?> = HashMap<String?, String?>()

    fun open(appletId: String?) {
        editing.clear()
        ui.pages.push(TAG + appletId, Supplier { page(appletId) }, null, true)
    }

    private fun rebuild(appletId: String?) {
        ui.pages.push(TAG + appletId, Supplier { page(appletId) }, null, true)
    }

    private fun page(appletId: String?): View? {
        val t = ui.tokens
        val entry = ui.entry(appletId)
        if (entry == null) return null
        val name = entry.optString("name")
        val services = Ui.strings(entry.optJSONArray("services"))
        val content = ui.column()
        content.setPadding(0, t.dp(8f), 0, t.dp(32f))
        content.addView(
            ui.paragraph(
                name + " sends some data to servers its developer runs. Each one needs its address and a token from the developer. Moksha keeps the token sealed on this phone.",
                Tokens.Type.BODY_LARGE, t.onSurfaceVariant
            )
        )
        if (services.isEmpty()) content.addView(
            ui.paragraph(
                name + " uses no outside services.",
                Tokens.Type.BODY_MEDIUM,
                t.onSurfaceVariant
            )
        )
        val store = ui.actions.connections()
        for (service in services) content.addView(card(appletId, service, store), t.margins(20, 16))
        return ui.page(
            t.header(
                "Service connections",
                false,
                Runnable { ui.pages.remove(TAG + appletId) }), content, null
        )
    }

    private fun card(appletId: String?, service: String?, store: Store): View {
        val t = ui.tokens
        val status = store.status(appletId, service)
        val key = appletId + "/" + service
        val form = !status.connected || editing.containsKey(key)
        val card = ui.column()
        card.setPadding(t.dp(16f), t.dp(14f), t.dp(16f), t.dp(16f))
        card.setBackground(t.outlined(t.surface, t.outlineVariant, 16f, false))
        val top = LinearLayout(ui.activity)
        top.setGravity(Gravity.CENTER_VERTICAL)
        top.addView(
            t.circleIcon(
                R.drawable.ic_services,
                t.secondaryContainer,
                t.onSecondaryContainer,
                40
            ), LinearLayout.LayoutParams(t.dp(40f), t.dp(40f))
        )
        val text = ui.column()
        text.addView(t.text(service, Tokens.Type.TITLE_MEDIUM, t.onSurface))
        if (status.connected) text.addView(
            t.text(
                Ui.host(status.address),
                Tokens.Type.BODY_MEDIUM,
                t.onSurfaceVariant
            )
        )
        val layout = LinearLayout.LayoutParams(0, -2, 1f)
        layout.setMarginStart(t.dp(12f))
        top.addView(text, layout)
        top.addView(
            if (status.failure != null)
                t.chip("Last request failed", Tokens.Chip.DANGER)
            else
                if (status.connected) t.chip(
                    "Connected",
                    Tokens.Chip.SUCCESS
                ) else t.chip("Not connected", Tokens.Chip.NEUTRAL)
        )
        card.addView(top)
        if (status.failure != null) {
            card.addView(
                t.banner(
                    R.drawable.ic_warning,
                    null,
                    status.failure,
                    t.errorContainer,
                    t.onErrorContainer,
                    0
                ), t.margins(0, 12)
            )
        }

        if (!form) {
            val buttons = LinearLayout(ui.activity)
            buttons.setPadding(0, t.dp(14f), 0, 0)
            val change = t.smallButton("Change", false)
            change.setOnClickListener(View.OnClickListener { v: View? ->
                editing.put(key, status.address)
                rebuild(appletId)
            })
            buttons.addView(change)
            val disconnect = t.smallButton("Disconnect", false)
            disconnect.setTextColor(t.danger)
            disconnect.setOnClickListener(View.OnClickListener { v: View? ->
                store.disconnect(appletId, service)
                editing.remove(key)
                rebuild(appletId)
            })
            val second = LinearLayout.LayoutParams(-2, -2)
            second.setMarginStart(t.dp(8f))
            buttons.addView(disconnect, second)
            card.addView(buttons)
            return card
        }

        card.addView(t.text("Address", Tokens.Type.LABEL_LARGE, t.onSurface), t.margins(0, 16))
        val address = field(
            "https://your-server.example",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        address.setText(if (status.connected) status.address else "")
        address.setContentDescription(service + " address")
        card.addView(address, t.margins(0, 6))
        card.addView(t.text("Token", Tokens.Type.LABEL_LARGE, t.onSurface), t.margins(0, 12))
        val token = field(
            if (status.connected) "Leave blank to keep the current token" else "Token from the developer",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        token.setContentDescription(service + " token")
        card.addView(token, t.margins(0, 6))
        val error = t.text("", Tokens.Type.BODY_SMALL, t.danger)
        error.setVisibility(View.GONE)
        card.addView(error, t.margins(0, 8))
        val buttons = LinearLayout(ui.activity)
        buttons.setPadding(0, t.dp(14f), 0, 0)
        val connect = t.smallButton(if (status.connected) "Save" else "Connect", true)
        connect.setOnClickListener(View.OnClickListener { v: View? ->
            val failure = store.save(
                appletId,
                service,
                address.getText().toString().trim { it <= ' ' },
                token.getText().toString()
            )
            if (failure != null) {
                error.setText(failure)
                error.setVisibility(View.VISIBLE)
                return@OnClickListener
            }
            editing.remove(key)
            rebuild(appletId)
        })
        buttons.addView(connect)
        if (status.connected) {
            val cancel = t.smallButton("Cancel", false)
            cancel.setOnClickListener(View.OnClickListener { v: View? ->
                editing.remove(key)
                rebuild(appletId)
            })
            val second = LinearLayout.LayoutParams(-2, -2)
            second.setMarginStart(t.dp(8f))
            buttons.addView(cancel, second)
        }
        card.addView(buttons)
        return card
    }

    private fun field(hint: String?, inputType: Int): EditText {
        val t = ui.tokens
        val field = EditText(ui.activity)
        field.setHint(hint)
        field.setSingleLine(true)
        field.setInputType(inputType)
        t.style(field, Tokens.Type.BODY_LARGE, t.onSurface)
        field.setHintTextColor(t.onSurfaceVariant)
        field.setPadding(t.dp(14f), t.dp(12f), t.dp(14f), t.dp(12f))
        field.setBackground(t.outlined(t.surface, t.outline, 12f, false))
        return field
    }

    companion object {
        const val TAG: String = "connections:"
    }
}
