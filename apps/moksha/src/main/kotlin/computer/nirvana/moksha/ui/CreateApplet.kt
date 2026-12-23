package computer.nirvana.moksha.ui

import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText

/** "Create a new applet" from an opened link: the user describes the applet they want for its website. */
object CreateApplet {
    const val TAG: String = "create-applet"

    @JvmStatic
    fun page(ui: Ui, url: String?): View {
        val t = ui.tokens
        val content = ui.column()
        content.setPadding(0, t.dp(8f), 0, t.dp(24f))
        content.addView(
            ui.paragraph(
                "Describe the applet you want for " + url + ": the screens, the data it keeps and what it does for you.",
                Tokens.Type.BODY_LARGE, t.onSurfaceVariant
            )
        )
        val field = EditText(ui.activity)
        field.setHint("What should this applet do?")
        field.setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        field.setMinLines(4)
        field.setGravity(Gravity.TOP or Gravity.START)
        t.style(field, Tokens.Type.BODY_LARGE, t.onSurface)
        field.setHintTextColor(t.onSurfaceVariant)
        field.setPadding(t.dp(16f), t.dp(14f), t.dp(16f), t.dp(14f))
        field.setBackground(t.outlined(t.surface, t.outline, 12f, false))
        field.setContentDescription("Applet description")
        content.addView(field, t.margins(20, 8))
        val create = t.button("Create applet")
        // TODO: build the applet from the description. Until the builder exists the button does nothing.
        create.setOnClickListener(View.OnClickListener { v: View? -> })
        return ui.page(
            t.header("Create a new applet", false, Runnable { ui.pages.remove(TAG) }),
            content,
            ui.footer(create)
        )
    }
}
