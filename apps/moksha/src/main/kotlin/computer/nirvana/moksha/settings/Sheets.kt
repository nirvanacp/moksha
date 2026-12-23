package computer.nirvana.moksha.settings

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDragHandleView

/**
 * Bottom sheets: a white sheet with a 24 dp top radius, a drag handle, an optional title and a
 * scrolling body. [.actions] lists choices, [.confirm] asks before a destructive step.
 */
object Sheets {
    /** Shows `content` in a sheet titled `title` (null for none) and returns the dialog. */
    fun show(context: Context, title: String?, content: View?): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val column = Kit.vertical(context)
        val r = Brand.dp(context, Brand.SHEET_RADIUS.toFloat()).toFloat()
        val shape = GradientDrawable()
        shape.setColor(Brand.SHEET)
        shape.setCornerRadii(floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f))
        column.setBackground(shape)
        column.addView(BottomSheetDragHandleView(context))
        if (title != null) {
            val heading = Brand.text(context, title, Brand.Style.SHEET_TITLE, Brand.INK)
            ViewCompat.setAccessibilityHeading(heading, true)
            heading.setPadding(
                Brand.dp(context, 20f),
                0,
                Brand.dp(context, 20f),
                Brand.dp(context, 8f)
            )
            column.addView(heading)
        }
        val scroll = ScrollView(context)
        scroll.setPadding(0, 0, 0, Brand.dp(context, 20f))
        scroll.setClipToPadding(false)
        scroll.addView(content, ViewGroup.LayoutParams(-1, -2))
        column.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        dialog.setContentView(column)
        val parent = column.getParent() as View?
        if (parent != null) parent.setBackgroundColor(Color.TRANSPARENT)
        val behavior: BottomSheetBehavior<*> = dialog.getBehavior()
        behavior.setSkipCollapsed(true)
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED)
        dialog.show()
        return dialog
    }

    /** An action sheet: one row per item; choosing one dismisses the sheet first. */
    @JvmStatic
    fun actions(context: Context, title: String?, items: MutableList<Item>): BottomSheetDialog {
        val list = Kit.vertical(context)
        lateinit var dialog: BottomSheetDialog
        var tiles = false
        for (item in items) tiles = tiles or item.applet
        // With applet tiles in the list, every leading icon takes the tile's width so the labels line up.
        val lead = Brand.dp(context, (if (tiles) 28 else 22).toFloat())
        for (item in items) {
            val row = Kit.horizontal(context)
            row.setGravity(Gravity.CENTER_VERTICAL)
            row.setMinimumHeight(Brand.dp(context, 52f))
            row.setPadding(Brand.dp(context, 20f), 0, Brand.dp(context, 20f), 0)
            row.setBackground(Brand.pressable(context, Brand.CARD, 0f, 0f))
            val color = if (item.danger) Brand.DANGER else Brand.INK
            if (item.applet || item.icon != 0) {
                val layout = LinearLayout.LayoutParams(lead, lead)
                layout.setMarginEnd(Brand.dp(context, 14f))
                val leading = if (item.applet)
                    Visuals.appletTile(
                        context,
                        item.label,
                        item.accent,
                        item.iconPath,
                        28,
                        false,
                        false
                    )
                else
                    Brand.icon(context, item.icon, if (item.danger) Brand.DANGER else Brand.MUTED)
                if (!item.applet && tiles) leading.setPadding(
                    Brand.dp(context, 3f),
                    Brand.dp(context, 3f),
                    Brand.dp(context, 3f),
                    Brand.dp(context, 3f)
                )
                row.addView(leading, layout)
            }
            row.addView(
                Brand.text(context, item.label, Brand.Style.ROW_TITLE, color),
                LinearLayout.LayoutParams(0, -2, 1f)
            )
            Visuals.hideChildren(row)
            row.setContentDescription(item.label)
            row.setOnClickListener(View.OnClickListener { v: View? ->
                dialog.dismiss()
                if (item.click != null) item.click.run()
            })
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        dialog = show(context, title, list)
        return dialog
    }

    /** A confirm sheet: body text, the confirming button (red when `danger`) and Cancel. */
    fun confirm(
        context: Context,
        title: String?,
        body: CharSequence?,
        label: String?,
        danger: Boolean,
        run: Runnable?
    ): BottomSheetDialog {
        val column = Kit.vertical(context)
        column.setPadding(Brand.dp(context, 20f), 0, Brand.dp(context, 20f), 0)
        if (body != null) column.addView(Brand.text(context, body, Brand.Style.BODY, Brand.MUTED))
        lateinit var dialog: BottomSheetDialog
        val confirmed = Runnable {
            dialog.dismiss()
            if (run != null) run.run()
        }
        val button: View? =
            if (danger) Controls.danger(context, label, confirmed) else Controls.primary(
                context,
                label,
                confirmed
            )
        column.addView(Controls.block(context, button, 18))
        column.addView(
            Controls.block(
                context,
                Controls.text(
                    context,
                    "Cancel",
                    Runnable { dialog.dismiss() }),
                6
            )
        )
        dialog = show(context, title, column)
        return dialog
    }

    /** One choice in an action sheet. */
    class Item(val icon: Int, val label: String?, val danger: Boolean, val click: Runnable?) {
        /** Set for an applet row: its tile leads the row instead of an icon. */
        var accent: String? = null
        var iconPath: String? = null
        var applet: Boolean = false

        companion object {
            /** A row led by the applet's own tile. */
            @JvmStatic
            fun applet(name: String?, accent: String?, iconPath: String?, click: Runnable?): Item {
                val item = Item(0, name, false, click)
                item.applet = true
                item.accent = accent
                item.iconPath = iconPath
                return item
            }
        }
    }
}
