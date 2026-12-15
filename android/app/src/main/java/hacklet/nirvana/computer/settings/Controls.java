package hacklet.nirvana.computer.settings;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import hacklet.nirvana.computer.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Interactive controls: buttons (primary, gold, secondary, ghost, danger, small, text, on
 * gradient), button pairs and the sticky action bar, switch, radio, check and checkbox rows,
 * segmented controls, filter chips, the underlined tab row, and the text, search, multiline,
 * composer and dropdown inputs.
 */
public final class Controls {
    private Controls() {}

    // -----------------------------------------------------------------------------------------
    // Buttons

    private static final int[][] ENABLED_STATES = {{-android.R.attr.state_enabled}, {}};

    private static MaterialButton base(Context context, String label, int fill, int textColor, int stroke, int heightDp, Brand.Style style) {
        MaterialButton button = new MaterialButton(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setBackgroundTintList(new ColorStateList(ENABLED_STATES, new int[] {fill == Color.TRANSPARENT ? fill : Brand.FIELD, fill}));
        button.setTextColor(new ColorStateList(ENABLED_STATES, new int[] {Brand.FAINT, textColor}));
        button.setRippleColor(ColorStateList.valueOf(Brand.alpha(textColor, 0.16f)));
        button.setCornerRadius(Brand.dp(context, Brand.BUTTON_RADIUS));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        int height = Brand.dp(context, heightDp);
        button.setMinHeight(height);
        button.setMinimumHeight(height);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.size);
        button.setTypeface(Brand.manrope(context, style.weight));
        button.setLetterSpacing(0f);
        button.setPadding(Brand.dp(context, 18), 0, Brand.dp(context, 18), 0);
        if (stroke != 0) {
            button.setStrokeColor(ColorStateList.valueOf(stroke));
            button.setStrokeWidth(Math.max(1, Brand.dp(context, 1)));
        }
        button.setElevation(0);
        button.setStateListAnimator(null);
        return button;
    }

    private static MaterialButton withIcon(Context context, MaterialButton button, int icon, int color) {
        if (icon != 0) {
            button.setIconResource(icon);
            button.setIconTint(new ColorStateList(ENABLED_STATES, new int[] {Brand.FAINT, color}));
            button.setIconSize(Brand.dp(context, 20));
            button.setIconPadding(Brand.dp(context, 8));
            button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        }
        return button;
    }

    private static MaterialButton click(MaterialButton button, Runnable click) {
        if (click != null) button.setOnClickListener(v -> click.run());
        return button;
    }

    /** The full-width primary action: filled Cardinal, white text, optional leading icon. */
    public static MaterialButton primary(Context context, String label, int icon, Runnable click) {
        return click(withIcon(context, base(context, label, Brand.ACCENT, Brand.ON_ACCENT, 0, Brand.BUTTON_HEIGHT, Brand.Style.BUTTON), icon, Brand.ON_ACCENT), click);
    }

    public static MaterialButton primary(Context context, String label, Runnable click) { return primary(context, label, 0, click); }

    /** The one highlight call to action per screen: the website's gold gradient button. */
    public static MaterialButton gold(Context context, String label, Runnable click) {
        MaterialButton button = base(context, label, Brand.GOLD, Brand.GOLD_INK, 0, Brand.BUTTON_HEIGHT, Brand.Style.BUTTON);
        GradientDrawable gradient = Brand.gradient(context, Brand.GOLD_GRADIENT, GradientDrawable.Orientation.TOP_BOTTOM, Brand.BUTTON_RADIUS);
        button.setBackgroundTintList(null);
        button.setBackground(Brand.pressable(context, gradient, Brand.BUTTON_RADIUS));
        return click(button, click);
    }

    /** A secondary (tonal) action: Cardinal text on the Cardinal tint. */
    public static MaterialButton secondary(Context context, String label, int icon, Runnable click) {
        return click(withIcon(context, base(context, label, Brand.ACCENT_TINT, Brand.ACCENT, 0, Brand.BUTTON_HEIGHT, Brand.Style.BUTTON), icon, Brand.ACCENT), click);
    }

    public static MaterialButton secondary(Context context, String label, Runnable click) { return secondary(context, label, 0, click); }

    /** A ghost (outlined) action on white. */
    public static MaterialButton ghost(Context context, String label, int icon, Runnable click) {
        return click(withIcon(context, base(context, label, Brand.CARD, Brand.INK, Brand.LINE, Brand.BUTTON_HEIGHT, Brand.Style.BUTTON), icon, Brand.INK), click);
    }

    /** A destructive action: filled red. */
    public static MaterialButton danger(Context context, String label, Runnable click) {
        return click(base(context, label, Brand.DANGER, Brand.dark() ? 0xFF2A0A07 : Color.WHITE, 0, Brand.BUTTON_HEIGHT, Brand.Style.BUTTON), click);
    }

    /** A small tonal pill ("Copy", "Get", "Update"): 32 dp to the eye, 44 dp to the finger. */
    public static MaterialButton small(Context context, String label, Runnable click) {
        MaterialButton button = base(context, label, Brand.ACCENT_TINT, Brand.ACCENT, 0, Brand.TOUCH, Brand.Style.BUTTON_SMALL);
        int inset = Brand.dp(context, 6);
        button.setInsetTop(inset);
        button.setInsetBottom(inset);
        button.setCornerRadius(Brand.dp(context, 999));
        button.setPadding(Brand.dp(context, 14), 0, Brand.dp(context, 14), 0);
        button.setMinWidth(Brand.dp(context, 56));
        button.setMinimumWidth(Brand.dp(context, 56));
        return click(button, click);
    }

    /** A small filled button, 40 dp, for the main action inside a card. */
    public static MaterialButton smallPrimary(Context context, String label, Runnable click) {
        MaterialButton button = base(context, label, Brand.ACCENT, Brand.ON_ACCENT, 0, Brand.BUTTON_SMALL_HEIGHT, Brand.Style.BUTTON_SMALL);
        button.setMinHeight(Brand.dp(context, Brand.TOUCH));
        return click(button, click);
    }

    /** A text (link) button in Cardinal, at least 44 dp tall. */
    public static MaterialButton text(Context context, String label, Runnable click) {
        MaterialButton button = base(context, label, Color.TRANSPARENT, Brand.ACCENT, 0, Brand.TOUCH, Brand.Style.BUTTON_SMALL);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        button.setPadding(Brand.dp(context, 10), 0, Brand.dp(context, 10), 0);
        return click(button, click);
    }

    /** A pill button on the ember gradient: solid white with Cardinal text, or translucent white. */
    public static MaterialButton onGradient(Context context, String label, boolean solid, Runnable click) {
        MaterialButton button = base(context, label, solid ? Color.WHITE : 0x38FFFFFF, solid ? Brand.ACCENT : Color.WHITE, 0, Brand.TOUCH, Brand.Style.BUTTON_SMALL);
        int inset = Brand.dp(context, 4);
        button.setInsetTop(inset);
        button.setInsetBottom(inset);
        button.setCornerRadius(Brand.dp(context, 999));
        return click(button, click);
    }

    /** Two buttons side by side, equal width. */
    public static LinearLayout pair(Context context, View start, View end) {
        LinearLayout pair = Kit.horizontal(context);
        pair.addView(start, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
        layout.setMarginStart(Brand.dp(context, 10));
        pair.addView(end, layout);
        return pair;
    }

    /** A sticky bottom bar of one to three equal buttons, white with a hairline on top. */
    public static LinearLayout actionBar(Context context, View... buttons) {
        LinearLayout outer = Kit.vertical(context);
        View line = new View(context);
        line.setBackgroundColor(Brand.LINE);
        outer.addView(line, new LinearLayout.LayoutParams(-1, Brand.hairline(context)));
        LinearLayout bar = Kit.horizontal(context);
        bar.setBackgroundColor(Brand.CARD);
        bar.setPadding(Brand.dp(context, 16), Brand.dp(context, 10), Brand.dp(context, 16), Brand.dp(context, 12));
        for (int i = 0; i < buttons.length; i++) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) layout.setMarginStart(Brand.dp(context, 8));
            bar.addView(buttons[i], layout);
        }
        outer.addView(bar);
        return outer;
    }

    /** A full-width button with the page side margin, as a page's main action. */
    public static View block(Context context, View button, int topDp) {
        FrameLayout frame = new FrameLayout(context);
        frame.setPadding(Brand.dp(context, 16), Brand.dp(context, topDp), Brand.dp(context, 16), 0);
        frame.addView(button, new FrameLayout.LayoutParams(-1, -2));
        return frame;
    }

    // -----------------------------------------------------------------------------------------
    // Switch, radio, check

    /** A switch in the Settings colours: green track when on. It announces its state. */
    public static MaterialSwitch switchView(Context context, boolean checked) {
        MaterialSwitch view = new MaterialSwitch(context);
        view.setChecked(checked);
        int[][] states = {{-android.R.attr.state_enabled}, {android.R.attr.state_checked}, {}};
        view.setTrackTintList(new ColorStateList(states, new int[] {Brand.LINE, Brand.SWITCH_ON, Brand.FIELD}));
        view.setThumbTintList(new ColorStateList(states, new int[] {Brand.CARD, Color.WHITE, Brand.FAINT}));
        view.setTrackDecorationTintList(new ColorStateList(states, new int[] {Brand.LINE, Brand.SWITCH_ON, Brand.FAINT}));
        view.setMinimumHeight(Brand.dp(context, Brand.TOUCH));
        return view;
    }

    /**
     * A switch row: optional section tile, title, subtitle and a switch. The whole row toggles,
     * and is read as a switch with its state. {@code lockedReason} non-null shows the switch
     * disabled with a lock (on or off as given) and adds the reason to the description.
     */
    public static Kit.RowLayout switchRow(Context context, int icon, int tile, String title, String subtitle,
                                          boolean checked, String lockedReason, Consumer<Boolean> change) {
        MaterialSwitch toggle = switchView(context, checked);
        toggle.setFocusable(false);
        toggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        boolean locked = lockedReason != null;
        Kit.Row row = new Kit.Row(context).title(title).subtitle(subtitle);
        if (icon != 0) row.tile(icon, tile);
        if (locked) {
            ImageView lock = Brand.icon(context, R.drawable.ns_lock, Brand.FAINT);
            lock.setLayoutParams(new LinearLayout.LayoutParams(Brand.dp(context, 16), Brand.dp(context, 16)));
            row.accessory(lock);
            toggle.setEnabled(false);
            if (!lockedReason.equals(subtitle)) row.state(lockedReason);
        }
        row.accessory(toggle);
        row.role("android.widget.Switch", checked);
        Kit.RowLayout built = row.click(locked ? null : () -> toggle.toggle()).build();
        toggle.setClickable(false);
        toggle.setOnCheckedChangeListener((button, on) -> {
            built.setAccessibilityDelegate(checkedDelegate("android.widget.Switch", on));
            stateDescription(built, on ? "On" : "Off");
            if (change != null) change.accept(on);
        });
        stateDescription(built, checked ? "On" : "Off");
        return built;
    }

    /** A radio row: a leading circle, title and subtitle; part of a single-choice group. */
    public static Kit.RowLayout radioRow(Context context, String title, String subtitle, boolean selected, boolean enabled, Runnable click) {
        View circle = new View(context);
        GradientDrawable ring = Brand.oval(Brand.CARD);
        ring.setStroke(Brand.dp(context, selected ? 6 : 1.5f), selected ? Brand.ACCENT : (enabled ? Brand.MUTED : Brand.FAINT));
        circle.setBackground(ring);
        Kit.RowLayout row = new Kit.Row(context).leading(circle, 22).title(title).subtitle(subtitle)
            .enabled(enabled, null).role("android.widget.RadioButton", selected).click(click).build();
        stateDescription(row, selected ? "Selected" : "Not selected");
        return row;
    }

    /** A checkmark-select row: title and subtitle, with a trailing check when selected. */
    public static Kit.RowLayout checkRow(Context context, String title, String subtitle, boolean selected, Runnable click) {
        Kit.RowLayout row = new Kit.Row(context).title(title).subtitle(subtitle).check(selected).click(click).build();
        stateDescription(row, selected ? "Selected" : "Not selected");
        return row;
    }

    /** A checkbox row for multi-select lists: a leading box, then any leading tile, title, subtitle. */
    public static Kit.RowLayout checkboxRow(Context context, View tile, int tileDp, String title, String subtitle,
                                            boolean checked, boolean enabled, Consumer<Boolean> change) {
        FrameLayout box = new FrameLayout(context);
        boolean[] state = {checked};
        Runnable paint = () -> {
            GradientDrawable shape = Brand.rounded(context, state[0] ? Brand.ACCENT : Brand.CARD, 6);
            if (!state[0]) shape.setStroke(Brand.dp(context, 1.5f), enabled ? Brand.MUTED : Brand.FAINT);
            box.setBackground(shape);
            box.removeAllViews();
            if (state[0]) box.addView(Brand.icon(context, R.drawable.ns_check, Brand.ON_ACCENT), new FrameLayout.LayoutParams(Brand.dp(context, 16), Brand.dp(context, 16), Gravity.CENTER));
        };
        paint.run();
        View leading = box;
        int leadingDp = 22;
        if (tile != null) {
            LinearLayout both = Kit.horizontal(context);
            both.addView(box, new LinearLayout.LayoutParams(Brand.dp(context, 22), Brand.dp(context, 22)));
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, tileDp), Brand.dp(context, tileDp));
            layout.setMarginStart(Brand.dp(context, 12));
            both.addView(tile, layout);
            leading = both;
            leadingDp = 22 + 12 + tileDp;
        }
        Kit.Row builder = new Kit.Row(context).title(title).subtitle(subtitle).enabled(enabled, null).role("android.widget.CheckBox", checked);
        Kit.RowLayout row = builder.build();
        // Leading is set after build so its width can differ from its height.
        row.leading = leading;
        leading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(leading, 0, new android.view.ViewGroup.LayoutParams(Brand.dp(context, leadingDp), Brand.dp(context, Math.max(22, tile == null ? 22 : tileDp))));
        row.inset = Brand.dp(context, 16 + leadingDp + 12);
        row.setBackground(Brand.pressable(context, Color.TRANSPARENT, 0, 0));
        stateDescription(row, checked ? "Checked" : "Not checked");
        row.setOnClickListener(v -> {
            if (!enabled) return;
            state[0] = !state[0];
            paint.run();
            row.setAccessibilityDelegate(checkedDelegate("android.widget.CheckBox", state[0]));
            stateDescription(row, state[0] ? "Checked" : "Not checked");
            if (change != null) change.accept(state[0]);
        });
        return row;
    }

    /** Sets the spoken state ("On", "Selected") on Android 11+, where the platform supports it. */
    public static void stateDescription(View view, String state) {
        if (android.os.Build.VERSION.SDK_INT >= 30) view.setStateDescription(state);
    }

    static View.AccessibilityDelegate checkedDelegate(String className, boolean checked) {
        return new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(className);
                info.setCheckable(true);
                info.setChecked(checked);
            }
        };
    }

    // -----------------------------------------------------------------------------------------
    // Segmented control, chips, tabs

    /** A 2- or 3-option segmented control. Each segment is read as a selected or unselected tab. */
    public static LinearLayout segmented(Context context, String[] options, int selected, IntConsumer change) {
        LinearLayout control = Kit.horizontal(context);
        int pad = Brand.dp(context, 3);
        control.setPadding(pad, pad, pad, pad);
        control.setBackground(Brand.rounded(context, Brand.FIELD, 11));
        int[] current = {selected};
        TextView[] segments = new TextView[options.length];
        Runnable paint = () -> {
            for (int i = 0; i < segments.length; i++) {
                boolean on = i == current[0];
                segments[i].setBackground(on ? Brand.rounded(context, Brand.CARD, 9) : null);
                segments[i].setTextColor(on ? Brand.INK : Brand.MUTED);
                segments[i].setSelected(on);
            }
        };
        for (int i = 0; i < options.length; i++) {
            int index = i;
            TextView segment = Brand.text(context, options[i], Brand.Style.BUTTON_SMALL, Brand.MUTED);
            segment.setGravity(Gravity.CENTER);
            segment.setMinHeight(Brand.dp(context, 38));
            Brand.lines(segment, 1);
            segment.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName("android.widget.RadioButton");
                    info.setCheckable(true);
                    info.setChecked(index == current[0]);
                }
            });
            segment.setOnClickListener(v -> {
                if (current[0] == index) return;
                current[0] = index;
                paint.run();
                if (change != null) change.accept(index);
            });
            segments[i] = segment;
            control.addView(segment, new LinearLayout.LayoutParams(0, -2, 1));
        }
        paint.run();
        control.setMinimumHeight(Brand.dp(context, Brand.TOUCH));
        return control;
    }

    /** One filter chip. */
    public static final class Chip {
        public final String label;
        public final int count;
        public final boolean dropdown;
        public final View tile;
        public final Runnable click;

        /** {@code count} 0 for none, {@code dropdown} adds a ⌄, {@code tile} a mini leading tile (or null). */
        public Chip(String label, int count, boolean dropdown, View tile, Runnable click) {
            this.label = label; this.count = count; this.dropdown = dropdown; this.tile = tile; this.click = click;
        }

        public Chip(String label, Runnable click) { this(label, 0, false, null, click); }
    }

    /** A horizontally scrolling row of filter chips; the selected one is filled ink. */
    public static HorizontalScrollView chips(Context context, List<Chip> chips, int selected) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout row = Kit.horizontal(context);
        row.setPadding(Brand.dp(context, 16), 0, Brand.dp(context, 16), 0);
        for (int i = 0; i < chips.size(); i++) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) layout.setMarginStart(Brand.dp(context, 8));
            row.addView(chip(context, chips.get(i), i == selected), layout);
        }
        scroll.addView(row);
        return scroll;
    }

    /** One chip, on its own (the quick-reply chips under a chat use this too). */
    public static LinearLayout chip(Context context, Chip spec, boolean selected) {
        LinearLayout chip = Kit.horizontal(context);
        chip.setMinimumHeight(Brand.dp(context, Brand.TOUCH));
        int fill = selected ? Brand.INK : Brand.CARD;
        int ink = selected ? Brand.CARD : Brand.INK;
        GradientDrawable shape = Brand.pill(fill);
        if (!selected) shape.setStroke(Math.max(1, Brand.dp(context, 1)), Brand.LINE);
        // Draw the 36 dp pill inside the 44 dp target.
        android.graphics.drawable.InsetDrawable inset = new android.graphics.drawable.InsetDrawable(shape, 0, Brand.dp(context, 4), 0, Brand.dp(context, 4));
        chip.setBackground(Brand.pressable(context, inset, 999));
        chip.setPadding(Brand.dp(context, spec.tile != null ? 8 : 14), 0, Brand.dp(context, 14), 0);
        if (spec.tile != null) {
            // A view that sized itself (a status dot) keeps its size; a mini tile gets 20 dp.
            android.view.ViewGroup.LayoutParams own = spec.tile.getLayoutParams();
            int width = own != null && own.width > 0 ? own.width : Brand.dp(context, 20);
            int height = own != null && own.height > 0 ? own.height : Brand.dp(context, 20);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(width, height);
            layout.setMarginEnd(Brand.dp(context, 6));
            spec.tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            chip.addView(spec.tile, layout);
        }
        chip.addView(Brand.text(context, spec.label, Brand.Style.BUTTON_SMALL, ink));
        if (spec.count > 0) {
            // A plain count, as in "All 6": a red badge here would read as an alert.
            TextView count = Brand.text(context, String.valueOf(spec.count), Brand.Style.BUTTON_SMALL, selected ? Brand.alpha(Brand.CARD, 0.8f) : Brand.MUTED);
            count.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.setMarginStart(Brand.dp(context, 5));
            chip.addView(count, layout);
        }
        if (spec.dropdown) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, 16), Brand.dp(context, 16));
            layout.setMarginStart(Brand.dp(context, 4));
            chip.addView(Brand.icon(context, R.drawable.ns_chevron_down, ink), layout);
        }
        chip.setContentDescription(spec.label + (spec.count > 0 ? ", " + spec.count : ""));
        chip.setSelected(selected);
        chip.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                if (!spec.dropdown) {
                    info.setCheckable(true);
                    info.setChecked(selected);
                }
            }
        });
        if (spec.click != null) chip.setOnClickListener(v -> spec.click.run());
        return chip;
    }

    /** The underlined tab row, with optional counts ({@code counts} may be null). */
    public static LinearLayout tabs(Context context, String[] labels, int[] counts, int selected, IntConsumer change) {
        LinearLayout outer = Kit.vertical(context);
        LinearLayout row = Kit.horizontal(context);
        row.setPadding(Brand.dp(context, 8), 0, Brand.dp(context, 8), 0);
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            boolean on = i == selected;
            LinearLayout tab = Kit.vertical(context);
            tab.setGravity(Gravity.CENTER_HORIZONTAL);
            String text = labels[i] + (counts != null && counts[i] >= 0 ? " " + counts[i] : "");
            TextView label = Brand.text(context, text, Brand.Style.BUTTON_SMALL, on ? Brand.ACCENT : Brand.MUTED);
            label.setGravity(Gravity.CENTER);
            label.setMinHeight(Brand.dp(context, 42));
            label.setPadding(Brand.dp(context, 10), 0, Brand.dp(context, 10), 0);
            tab.addView(label, new LinearLayout.LayoutParams(-2, -2));
            View underline = new View(context);
            underline.setBackground(on ? Brand.rounded(context, Brand.ACCENT, 2) : null);
            tab.addView(underline, new LinearLayout.LayoutParams(-1, Brand.dp(context, 2.5f)));
            tab.setContentDescription(text);
            tab.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setSelected(on);
                }
            });
            tab.setOnClickListener(v -> { if (index != selected && change != null) change.accept(index); });
            row.addView(tab, new LinearLayout.LayoutParams(-2, -2));
        }
        outer.addView(row);
        View line = new View(context);
        line.setBackgroundColor(Brand.LINE);
        outer.addView(line, new LinearLayout.LayoutParams(-1, Brand.hairline(context)));
        return outer;
    }

    // -----------------------------------------------------------------------------------------
    // Inputs

    /** Read the clipboard only when the user presses the field's paste button. */
    public static TextInputLayout repositoryField(Context context, String value, String helper, Consumer<String> change) {
        TextInputLayout field = field(context, "Repository", value, helper, change);
        field.setEndIconMode(TextInputLayout.END_ICON_CUSTOM);
        field.setEndIconDrawable(R.drawable.ns_clipboard);
        field.setEndIconTintList(ColorStateList.valueOf(Brand.ACCENT));
        field.setEndIconContentDescription("Paste from clipboard");
        field.setEndIconCheckable(false);
        field.setErrorIconDrawable(null);
        field.setEndIconOnClickListener(v -> {
            ClipboardManager manager = context.getSystemService(ClipboardManager.class);
            ClipData clip = manager == null ? null : manager.getPrimaryClip();
            ClipData.Item item = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0);
            CharSequence text = item == null ? null : item.getText();
            if (text == null && item != null && item.getUri() != null) text = item.getUri().toString();
            String pasted = text == null ? "" : text.toString().trim();
            if (pasted.isEmpty()) {
                android.widget.Toast.makeText(context, "Nothing to paste. Copy a repository link or name first.",
                    android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            field.setError(null);
            EditText input = field.getEditText();
            input.setText(pasted);
            input.setSelection(input.length());
        });
        return field;
    }

    /**
     * An outlined text field with a floating label and helper text. {@code change} gets every
     * edit; the field is {@link TextInputLayout#getEditText()}.
     */
    public static TextInputLayout field(Context context, String label, String value, String helper, Consumer<String> change) {
        TextInputLayout layout = new TextInputLayout(context, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        layout.setHint(label);
        layout.setBoxStrokeColor(Brand.ACCENT);
        layout.setHintTextColor(ColorStateList.valueOf(Brand.ACCENT));
        layout.setDefaultHintTextColor(ColorStateList.valueOf(Brand.MUTED));
        float radius = Brand.dp(context, 12);
        layout.setBoxCornerRadii(radius, radius, radius, radius);
        layout.setBoxBackgroundColor(Brand.CARD);
        layout.setTypeface(Brand.manrope(context, 400));
        if (helper != null) layout.setHelperText(helper);
        TextInputEditText edit = new TextInputEditText(layout.getContext());
        edit.setText(value);
        Brand.style(edit, Brand.Style.VALUE, Brand.INK);
        edit.setSingleLine(true);
        edit.setMinHeight(Brand.dp(context, 52));
        layout.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        watch(edit, change);
        return layout;
    }

    /** The filled search field with a clear button. {@link #input} is the edit text. */
    public static final class SearchField extends LinearLayout {
        public final EditText input;

        SearchField(Context context, String hint, Consumer<String> change) {
            super(context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(Brand.dp(context, 10), 0, Brand.dp(context, 2), 0);
            setBackground(Brand.rounded(context, Brand.FIELD, Brand.SEARCH_RADIUS));
            setMinimumHeight(Brand.dp(context, Brand.TOUCH));
            addView(Brand.icon(context, R.drawable.ns_search, Brand.MUTED), new LayoutParams(Brand.dp(context, 18), Brand.dp(context, 18)));
            input = new EditText(context);
            input.setHint(hint);
            input.setHintTextColor(Brand.FAINT);
            Brand.style(input, Brand.Style.VALUE, Brand.INK);
            input.setBackground(null);
            input.setSingleLine(true);
            input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_FILTER);
            input.setPadding(Brand.dp(context, 8), 0, Brand.dp(context, 4), 0);
            addView(input, new LayoutParams(0, Brand.dp(context, Brand.TOUCH), 1));
            FrameLayout clear = Kit.iconButton(context, R.drawable.ns_close, "Clear search", 0, () -> input.setText(""));
            ((FrameLayout) clear.getChildAt(0)).setBackground(Brand.pressable(context, Brand.oval(Brand.alpha(Brand.MUTED, 0.18f)), 12));
            clear.getChildAt(0).setLayoutParams(new FrameLayout.LayoutParams(Brand.dp(context, 22), Brand.dp(context, 22), Gravity.CENTER));
            ((ImageView) ((FrameLayout) clear.getChildAt(0)).getChildAt(0)).setLayoutParams(new FrameLayout.LayoutParams(Brand.dp(context, 13), Brand.dp(context, 13), Gravity.CENTER));
            clear.setVisibility(GONE);
            addView(clear, new LayoutParams(Brand.dp(context, Brand.TOUCH), Brand.dp(context, Brand.TOUCH)));
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    clear.setVisibility(s.length() > 0 ? VISIBLE : GONE);
                    if (change != null) change.accept(s.toString());
                }
            });
        }
    }

    public static SearchField search(Context context, String hint, Consumer<String> change) {
        return new SearchField(context, hint, change);
    }

    /** A multiline field on white with a hairline border, for comments and report text. */
    public static EditText multiline(Context context, String hint, String value, int minLines, Consumer<String> change) {
        EditText edit = new EditText(context);
        edit.setHint(hint);
        edit.setHintTextColor(Brand.FAINT);
        edit.setText(value);
        Brand.style(edit, Brand.Style.BODY, Brand.INK);
        edit.setGravity(Gravity.TOP | Gravity.START);
        edit.setMinLines(minLines);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        int pad = Brand.dp(context, 14);
        edit.setPadding(pad, Brand.dp(context, 12), pad, Brand.dp(context, 12));
        edit.setBackground(Kit.stroke(context, Brand.CARD, Brand.LINE, 12));
        watch(edit, change);
        return edit;
    }

    /** The chat composer bar: attach, the field, mic, and the round send button. */
    public static LinearLayout composer(Context context, String hint, Runnable attach, Runnable mic, Consumer<String> send) {
        LinearLayout bar = Kit.horizontal(context);
        bar.setBackgroundColor(Brand.CARD);
        bar.setPadding(Brand.dp(context, 8), Brand.dp(context, 6), Brand.dp(context, 8), Brand.dp(context, 6));
        if (attach != null) bar.addView(Kit.iconButton(context, R.drawable.ns_paperclip, "Attach", 0, attach));
        EditText field = new EditText(context);
        field.setHint(hint);
        field.setHintTextColor(Brand.FAINT);
        Brand.style(field, Brand.Style.VALUE, Brand.INK);
        field.setBackground(Brand.rounded(context, Brand.FIELD, 20));
        field.setPadding(Brand.dp(context, 14), Brand.dp(context, 8), Brand.dp(context, 14), Brand.dp(context, 8));
        field.setMaxLines(4);
        field.setMinHeight(Brand.dp(context, 40));
        LinearLayout.LayoutParams fieldLayout = new LinearLayout.LayoutParams(0, -2, 1);
        fieldLayout.setMargins(Brand.dp(context, 4), 0, Brand.dp(context, 4), 0);
        bar.addView(field, fieldLayout);
        if (mic != null) bar.addView(Kit.iconButton(context, R.drawable.ns_mic, "Voice input", 0, mic));
        FrameLayout sendButton = new FrameLayout(context);
        sendButton.setBackground(Brand.pressable(context, Brand.oval(Brand.ACCENT), 20));
        sendButton.addView(Brand.icon(context, R.drawable.ns_arrow_up, Brand.ON_ACCENT), new FrameLayout.LayoutParams(Brand.dp(context, 20), Brand.dp(context, 20), Gravity.CENTER));
        sendButton.setContentDescription("Send");
        sendButton.setOnClickListener(v -> {
            String text = field.getText().toString().trim();
            if (text.isEmpty() || send == null) return;
            send.accept(text);
            field.setText("");
        });
        bar.addView(sendButton, new LinearLayout.LayoutParams(Brand.dp(context, Brand.TOUCH), Brand.dp(context, Brand.TOUCH)));
        return bar;
    }

    /** Dropdown value text with a ⌄, opening a picker (usually a sheet). */
    public static LinearLayout dropdown(Context context, String label, String value, Runnable click) {
        LinearLayout drop = Kit.horizontal(context);
        drop.setMinimumHeight(Brand.dp(context, Brand.TOUCH));
        drop.setPadding(Brand.dp(context, 6), 0, Brand.dp(context, 4), 0);
        drop.setBackground(Brand.pressable(context, Color.TRANSPARENT, 8, 8));
        drop.addView(Brand.text(context, value, Brand.Style.VALUE, Brand.ACCENT));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, 16), Brand.dp(context, 16));
        layout.setMarginStart(Brand.dp(context, 4));
        drop.addView(Brand.icon(context, R.drawable.ns_chevron_down, Brand.ACCENT), layout);
        drop.setContentDescription(label + ", " + value + ", change");
        drop.setOnClickListener(v -> click.run());
        return drop;
    }

    /** The outlined account selector chip: avatar, text and ⌄. */
    public static LinearLayout accountChip(Context context, String initials, String text, Runnable click) {
        LinearLayout chip = Kit.horizontal(context);
        chip.setMinimumHeight(Brand.dp(context, Brand.TOUCH));
        GradientDrawable shape = Brand.pill(Brand.CARD);
        shape.setStroke(Math.max(1, Brand.dp(context, 1)), Brand.LINE);
        chip.setBackground(Brand.pressable(context, new android.graphics.drawable.InsetDrawable(shape, 0, Brand.dp(context, 3), 0, Brand.dp(context, 3)), 999));
        chip.setPadding(Brand.dp(context, 6), 0, Brand.dp(context, 10), 0);
        chip.addView(Kit.avatar(context, initials, 26, null, null), new LinearLayout.LayoutParams(Brand.dp(context, 26), Brand.dp(context, 26)));
        TextView label = Brand.text(context, text, Brand.Style.BUTTON_SMALL, Brand.INK);
        label.setPadding(Brand.dp(context, 8), 0, Brand.dp(context, 4), 0);
        chip.addView(label);
        chip.addView(Brand.icon(context, R.drawable.ns_chevron_down, Brand.MUTED), new LinearLayout.LayoutParams(Brand.dp(context, 16), Brand.dp(context, 16)));
        chip.setContentDescription(text + ", switch account");
        if (click != null) chip.setOnClickListener(v -> click.run());
        return chip;
    }

    private static void watch(EditText edit, Consumer<String> change) {
        if (change == null) return;
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { change.accept(s.toString()); }
        });
    }
}
