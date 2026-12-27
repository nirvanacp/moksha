package computer.nirvana.moksha.runtime

import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.*

/** Only an interactive website may ask. Cover, navigation and teardown dismiss the current prompt. */
internal class GeckoPrompts(private val context: Context, private val visible: () -> String?) : PromptDelegate {
    private var current: AlertDialog? = null

    fun dismiss() { current?.dismiss() }

    private fun ask(prompt: BasePrompt, message: String?, host: String? = visible(),
                    configure: AlertDialog.Builder.() -> (() -> PromptResponse)): GeckoResult<PromptResponse?> {
        if (host == null || current != null) return GeckoResult.fromValue(prompt.dismiss())
        val result = GeckoResult<PromptResponse?>()
        val builder = AlertDialog.Builder(context).setTitle(host)
        if (!message.isNullOrEmpty()) builder.setMessage(message)
        val answer = builder.configure()
        val dialog = builder.setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (!prompt.isComplete && visible() != null) result.complete(answer())
            }.create()
        current = dialog
        prompt.setDelegate(object : PromptInstanceDelegate {
            override fun onPromptDismiss(dismissed: BasePrompt) { dialog.dismiss() }
        })
        dialog.setOnDismissListener {
            if (current === dialog) current = null
            if (!prompt.isComplete) result.complete(prompt.dismiss())
        }
        dialog.show()
        return result
    }

    override fun onAlertPrompt(s: GeckoSession, prompt: AlertPrompt) =
        ask(prompt, prompt.message) { { prompt.dismiss() } }

    override fun onButtonPrompt(s: GeckoSession, prompt: ButtonPrompt) =
        ask(prompt, prompt.message) { { prompt.confirm(ButtonPrompt.Type.POSITIVE) } }

    override fun onTextPrompt(s: GeckoSession, prompt: TextPrompt) =
        ask(prompt, prompt.message) {
            val field = EditText(context).apply { setText(prompt.defaultValue) }
            setView(field)
            return@ask { prompt.confirm(field.text.toString()) }
        }

    override fun onDateTimePrompt(s: GeckoSession, prompt: DateTimePrompt) =
        ask(prompt, when (prompt.type) {
            DateTimePrompt.Type.DATE -> "Date (YYYY-MM-DD)"
            DateTimePrompt.Type.MONTH -> "Month (YYYY-MM)"
            DateTimePrompt.Type.WEEK -> "Week (YYYY-Www)"
            DateTimePrompt.Type.TIME -> "Time (HH:mm)"
            else -> "Date and time (YYYY-MM-DDTHH:mm)"
        }) {
            val field = EditText(context).apply { setText(prompt.defaultValue) }
            setView(field)
            return@ask { prompt.confirm(field.text.toString()) }
        }

    override fun onChoicePrompt(s: GeckoSession, prompt: ChoicePrompt) = ask(prompt, null) {
        val choices = mutableListOf<ChoicePrompt.Choice>()
        fun add(choice: ChoicePrompt.Choice) {
            if (choice.disabled || choice.separator) return
            choice.items?.let { it.forEach(::add) } ?: choices.add(choice)
        }
        prompt.choices.forEach(::add)
        val labels = choices.map { it.label }.toTypedArray()
        if (prompt.type == ChoicePrompt.Type.MULTIPLE) {
            val selected = BooleanArray(choices.size) { choices[it].selected }
            setMultiChoiceItems(labels, selected) { _, which, checked -> selected[which] = checked }
            return@ask { prompt.confirm(choices.filterIndexed { i, _ -> selected[i] }.toTypedArray()) }
        }
        var selected = choices.indexOfFirst { it.selected }
        setSingleChoiceItems(labels, selected) { _, which -> selected = which }
        return@ask { choices.getOrNull(selected)?.let { prompt.confirm(it) } ?: prompt.dismiss() }
    }

    override fun onAuthPrompt(s: GeckoSession, prompt: AuthPrompt): GeckoResult<PromptResponse?> {
        val uri = Uri.parse(prompt.authOptions.uri.orEmpty())
        val host = uri.host?.takeIf { uri.scheme == "https" && it == visible() }
        return ask(prompt, "Website sign-in", host) {
            val passwordOnly = prompt.authOptions.flags and AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
            val user = EditText(context).apply { hint = "Username" }
            val password = EditText(context).apply {
                hint = "Password"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                isSaveEnabled = false
            }
            setView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                if (!passwordOnly) addView(user)
                addView(password)
            })
            return@ask {
                if (passwordOnly) prompt.confirm(password.text.toString())
                else prompt.confirm(user.text.toString(), password.text.toString())
            }
        }
    }
}
