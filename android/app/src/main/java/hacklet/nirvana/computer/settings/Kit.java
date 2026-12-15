package hacklet.nirvana.computer.settings;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import hacklet.nirvana.computer.R;
import java.util.ArrayList;
import java.util.List;

/**
 * Layout components for Moksha screens: the page scaffold and its top bars (large
 * title, back + large title, centered title, full-screen flow), section headers and footers, the
 * grouped card, every row variant through {@link Row}, the hero, quick-action tiles, the extended
 * FAB, comments, and the empty, loading, error, offline and rate-limited states.
 *
 * <p>Every factory is static and takes a {@link Context}. A typical screen:
 *
 * <pre>
 * Kit.Page page = new Kit.Page(context, null);
 * page.add(Kit.largeTitle(context, "Data"));
 * page.add(Kit.section(context, "Tools"));
 * Kit.Card card = page.card();
 * card.add(new Kit.Row(context).tile(R.drawable.ns_stethoscope, Brand.TILE_LOGS).title("Diagnostics").chevron().click(open).build());
 * return page.root;
 * </pre>
 */
public final class Kit {
    private Kit() {}

    // -----------------------------------------------------------------------------------------
    // Page scaffold

    /**
     * A page: a {@link Brand#PAGE} frame holding an optional fixed top bar, a vertical scroll of
     * content, an optional sticky bottom bar and an optional FAB. {@link #root} is what a screen
     * returns; its tag is the page, so {@code Nav} can save and restore {@link #scroll}.
     */
    public static final class Page {
        public final FrameLayout root;
        public final ScrollView scroll;
        /** The scrolling column. Add with {@link #add}, which applies the 16 dp side margin to cards. */
        public final LinearLayout column;
        private final LinearLayout frame;
        private final Context context;

        /** {@code fixedTop} (such as {@link #bar}) stays put above the scroll; null for none. */
        public Page(Context context, View fixedTop) {
            this.context = context;
            root = new FrameLayout(context);
            root.setBackgroundColor(Brand.PAGE);
            root.setTag(this);
            frame = new LinearLayout(context);
            frame.setOrientation(LinearLayout.VERTICAL);
            root.addView(frame, new FrameLayout.LayoutParams(-1, -1));
            if (fixedTop != null) frame.addView(fixedTop, new LinearLayout.LayoutParams(-1, -2));
            scroll = new ScrollView(context);
            scroll.setFillViewport(true);
            scroll.setClipToPadding(false);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setPadding(0, 0, 0, Brand.dp(context, 32));
            scroll.addView(column, new FrameLayout.LayoutParams(-1, -2));
            frame.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        }

        /** Adds a full-width view. */
        public Page add(View view) {
            column.addView(view, new LinearLayout.LayoutParams(-1, -2));
            return this;
        }

        /** Adds a view with the card side margin (16 dp) and a top margin. */
        public Page inset(View view, int topDp) {
            column.addView(view, margins(context, Brand.CARD_MARGIN, topDp, 0));
            return this;
        }

        /** Adds and returns a new grouped card. */
        public Card card() {
            Card card = new Card(context);
            column.addView(card, margins(context, Brand.CARD_MARGIN, 0, 0));
            return card;
        }

        /** A bar pinned under the scroll, such as {@link Controls#actionBar}. */
        public Page bottom(View bar) {
            frame.addView(bar, new LinearLayout.LayoutParams(-1, -2));
            return this;
        }

        /** An extended FAB at the bottom end. Adds bottom padding so the last row stays reachable. */
        public Page fab(View fab) {
            FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            int margin = Brand.dp(context, 16);
            layout.setMargins(margin, margin, margin, margin);
            root.addView(fab, layout);
            column.setPadding(0, 0, 0, Brand.dp(context, 96));
            return this;
        }
    }

    /** Layout params: full width, {@code sideDp} side margins, top and bottom margins. */
    public static LinearLayout.LayoutParams margins(Context context, int sideDp, int topDp, int bottomDp) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.setMargins(Brand.dp(context, sideDp), Brand.dp(context, topDp), Brand.dp(context, sideDp), Brand.dp(context, bottomDp));
        return layout;
    }

    // -----------------------------------------------------------------------------------------
    // Top bars

    /** (L) The root-tab header: a large title with trailing round buttons and the avatar. */
    public static LinearLayout largeTitle(Context context, String title, View... trailing) {
        LinearLayout bar = horizontal(context);
        bar.setPadding(Brand.dp(context, 20), Brand.dp(context, 14), Brand.dp(context, 12), Brand.dp(context, 6));
        TextView text = Brand.heading(context, title, Brand.Style.LARGE_TITLE);
        bar.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        for (View view : trailing) {
            if (view == null) continue;
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.setMarginStart(Brand.dp(context, 4));
            bar.addView(view, layout);
        }
        return bar;
    }

    /** (B) An accent back link on its own row, the large title, and an optional intro paragraph. */
    public static LinearLayout backTitle(Context context, String parent, Runnable back, String title, CharSequence intro) {
        LinearLayout column = vertical(context);
        column.setPadding(0, Brand.dp(context, 4), 0, Brand.dp(context, 6));
        LinearLayout link = backLink(context, parent, back);
        LinearLayout.LayoutParams linkLayout = new LinearLayout.LayoutParams(-2, -2);
        linkLayout.setMarginStart(Brand.dp(context, 8));
        column.addView(link, linkLayout);
        TextView text = Brand.heading(context, title, Brand.Style.LARGE_TITLE);
        text.setPadding(Brand.dp(context, 20), Brand.dp(context, 2), Brand.dp(context, 20), 0);
        column.addView(text);
        if (intro != null) {
            TextView body = Brand.text(context, intro, Brand.Style.BODY, Brand.MUTED);
            body.setPadding(Brand.dp(context, 20), Brand.dp(context, 8), Brand.dp(context, 20), 0);
            column.addView(body);
        }
        return column;
    }

    /** The accent "‹ Parent" link, at least 44 dp tall, read as "Back to Parent". */
    public static LinearLayout backLink(Context context, String parent, Runnable back) {
        LinearLayout link = horizontal(context);
        link.setMinimumHeight(Brand.dp(context, Brand.TOUCH));
        link.setPadding(Brand.dp(context, 6), 0, Brand.dp(context, 10), 0);
        ImageView chevron = Brand.icon(context, R.drawable.ns_chevron_left, Brand.ACCENT);
        link.addView(chevron, new LinearLayout.LayoutParams(Brand.dp(context, 22), Brand.dp(context, 22)));
        TextView label = Brand.text(context, parent == null ? "Back" : parent, Brand.Style.VALUE, Brand.ACCENT);
        Brand.lines(label, 1);
        link.addView(label);
        link.setBackground(Brand.pressable(context, Color.TRANSPARENT, 10, 10));
        link.setContentDescription(parent == null ? "Back" : "Back to " + parent);
        link.setOnClickListener(v -> back.run());
        return link;
    }

    /** (C) A fixed bar: the back link at the start, a centered bold title, trailing icon buttons. */
    public static FrameLayout bar(Context context, String parent, Runnable back, String title, View... trailing) {
        FrameLayout bar = new FrameLayout(context);
        bar.setBackgroundColor(Brand.PAGE);
        bar.setMinimumHeight(Brand.dp(context, 52));
        int side = Brand.dp(context, 8);
        bar.setPadding(side, Brand.dp(context, 4), side, Brand.dp(context, 4));
        TextView text = Brand.heading(context, title, Brand.Style.BAR_TITLE);
        Brand.lines(text, 1);
        text.setGravity(Gravity.CENTER);
        LinearLayout end = horizontal(context);
        for (View view : trailing) if (view != null) end.addView(view);
        if (Brand.fontScale(context) > 1.3f) {
            // Large text outgrows the fixed room beside a centered title: lay the bar out as a row instead,
            // the title taking what the back link and buttons leave and wrapping once.
            LinearLayout row = horizontal(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            if (back != null) row.addView(backLink(context, parent, back));
            text.setMaxLines(2);
            LinearLayout.LayoutParams titleLayout = new LinearLayout.LayoutParams(0, -2, 1);
            titleLayout.setMargins(Brand.dp(context, 4), 0, Brand.dp(context, 4), 0);
            row.addView(text, titleLayout);
            row.addView(end);
            bar.addView(row, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
            return bar;
        }
        if (back != null) bar.addView(backLink(context, parent, back), new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        FrameLayout.LayoutParams titleLayout = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        int room = Brand.dp(context, 96);
        titleLayout.setMargins(room, 0, room, 0);
        bar.addView(text, titleLayout);
        bar.addView(end, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        return bar;
    }

    /** (F) A full-screen flow bar with text actions such as "Skip" and "Done"; either can be null. */
    public static FrameLayout flowBar(Context context, String start, Runnable startClick, String end, Runnable endClick) {
        FrameLayout bar = new FrameLayout(context);
        bar.setMinimumHeight(Brand.dp(context, 52));
        bar.setPadding(Brand.dp(context, 8), Brand.dp(context, 4), Brand.dp(context, 8), Brand.dp(context, 4));
        if (start != null) bar.addView(Controls.text(context, start, startClick), new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        if (end != null) bar.addView(Controls.text(context, end, endClick), new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        return bar;
    }

    /** A round 40 dp icon button inside a 44 dp target, with an optional count badge. */
    public static FrameLayout iconButton(Context context, int icon, String description, int badge, Runnable click) {
        FrameLayout frame = new FrameLayout(context);
        int size = Brand.dp(context, Brand.TOUCH);
        frame.setMinimumWidth(size);
        frame.setMinimumHeight(size);
        FrameLayout circle = new FrameLayout(context);
        circle.setBackground(Brand.pressable(context, Brand.oval(Brand.CARD), 20));
        circle.addView(Brand.icon(context, icon, Brand.INK), new FrameLayout.LayoutParams(Brand.dp(context, 21), Brand.dp(context, 21), Gravity.CENTER));
        frame.addView(circle, new FrameLayout.LayoutParams(Brand.dp(context, 40), Brand.dp(context, 40), Gravity.CENTER));
        if (badge > 0) {
            TextView count = Status.badge(context, badge);
            count.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            frame.addView(count, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        }
        frame.setContentDescription(badge > 0 ? description + ", " + badge : description);
        frame.setOnClickListener(v -> click.run());
        return frame;
    }

    /** A round avatar: initials on Cardinal, or a person glyph when {@code initials} is null. */
    public static FrameLayout avatar(Context context, String initials, int sizeDp, String description, Runnable click) {
        FrameLayout frame = new FrameLayout(context);
        int touch = Brand.dp(context, Math.max(sizeDp, click == null ? sizeDp : Brand.TOUCH));
        frame.setMinimumWidth(touch);
        frame.setMinimumHeight(touch);
        View face;
        if (initials == null) {
            FrameLayout circle = new FrameLayout(context);
            circle.setBackground(Brand.oval(Brand.ACCENT_TINT));
            int glyph = Math.round(sizeDp * 0.56f);
            circle.addView(Brand.icon(context, R.drawable.ns_person, Brand.ACCENT), new FrameLayout.LayoutParams(Brand.dp(context, glyph), Brand.dp(context, glyph), Gravity.CENTER));
            face = circle;
        } else {
            TextView letters = Brand.text(context, initials, Brand.Style.LABEL, Brand.ON_ACCENT);
            letters.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Math.max(10, sizeDp * 0.38f));
            letters.setTypeface(Brand.manrope(context, 700));
            letters.setGravity(Gravity.CENTER);
            letters.setBackground(Brand.oval(Brand.ACCENT));
            face = letters;
        }
        face.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(face, new FrameLayout.LayoutParams(Brand.dp(context, sizeDp), Brand.dp(context, sizeDp), Gravity.CENTER));
        if (description != null) frame.setContentDescription(description);
        if (click != null) {
            frame.setOnClickListener(v -> click.run());
            frame.setBackground(Brand.pressable(context, Color.TRANSPARENT, 999, 999));
        }
        return frame;
    }

    // -----------------------------------------------------------------------------------------
    // Section header and footer

    /** A section header: small muted capitals over a card. */
    public static LinearLayout section(Context context, String label) {
        return section(context, label, (View) null);
    }

    /** A section header with a trailing accent link ("See all", "Manage"). */
    public static LinearLayout section(Context context, String label, String link, Runnable click) {
        TextView view = Brand.text(context, link, Brand.Style.SUBTITLE, Brand.ACCENT);
        view.setTypeface(Brand.manrope(context, 600));
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setMinHeight(Brand.dp(context, Brand.TOUCH));
        view.setPadding(Brand.dp(context, 8), 0, Brand.dp(context, 8), 0);
        view.setBackground(Brand.pressable(context, Color.TRANSPARENT, 8, 8));
        view.setContentDescription(link + ", " + label);
        view.setOnClickListener(v -> click.run());
        return section(context, label, view);
    }

    /** A section header with trailing muted meta text ("2 of 3 free", "Drag to reorder"). */
    public static LinearLayout sectionMeta(Context context, String label, String meta) {
        return section(context, label, Brand.text(context, meta, Brand.Style.SUBTITLE, Brand.MUTED));
    }

    /** A section header with the gray "Preview" pill: the section shows sample data. */
    public static LinearLayout sectionPreview(Context context, String label) {
        return section(context, label, Status.preview(context));
    }

    /** A section header with any trailing view. */
    public static LinearLayout section(Context context, String label, View trailing) {
        LinearLayout header = horizontal(context);
        header.setPadding(Brand.dp(context, 32), Brand.dp(context, 22), Brand.dp(context, trailing instanceof TextView && trailing.isClickable() ? 20 : 32), Brand.dp(context, 8));
        TextView text = Brand.text(context, label, Brand.Style.SECTION, Brand.MUTED);
        androidx.core.view.ViewCompat.setAccessibilityHeading(text, true);
        header.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) header.addView(trailing);
        if (trailing != null && trailing.isClickable()) header.setPadding(header.getPaddingLeft(), Brand.dp(context, 10), header.getPaddingRight(), 0);
        return header;
    }

    /** The short paragraph under a root tab's large title, aligned with the title. */
    public static TextView intro(Context context, CharSequence text) {
        TextView view = Brand.text(context, text, Brand.Style.BODY, Brand.MUTED);
        view.setPadding(Brand.dp(context, 20), 0, Brand.dp(context, 24), Brand.dp(context, 4));
        return view;
    }

    /** Footnote text under a card. */
    public static TextView footer(Context context, CharSequence text) {
        TextView view = Brand.text(context, text, Brand.Style.FOOTER, Brand.MUTED);
        view.setPadding(Brand.dp(context, 32), Brand.dp(context, 8), Brand.dp(context, 32), 0);
        return view;
    }

    /** The footer under a preview section. */
    public static TextView previewFooter(Context context) {
        return footer(context, "This preview uses sample data.");
    }

    /** Centered footer meta, such as the version and ids under a page; use {@link #mono} for ids. */
    public static TextView footerMeta(Context context, CharSequence text) {
        TextView view = Brand.text(context, text, Brand.Style.FOOTER, Brand.MUTED);
        view.setGravity(Gravity.CENTER);
        view.setPadding(Brand.dp(context, 32), Brand.dp(context, 24), Brand.dp(context, 32), Brand.dp(context, 8));
        view.setTextIsSelectable(true);
        return view;
    }

    /** Text set in JetBrains Mono, to mix into other text. */
    public static CharSequence mono(Context context, String text) {
        SpannableString span = new SpannableString(text);
        span.setSpan(new Brand.FontSpan(Brand.mono(context, 400)), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return span;
    }

    // -----------------------------------------------------------------------------------------
    // Grouped card

    /** A white card, radius 16, no shadow. {@link #add} puts an inset hairline between rows. */
    public static final class Card extends LinearLayout {
        public Card(Context context) {
            super(context);
            setOrientation(VERTICAL);
            android.graphics.drawable.GradientDrawable shape = Brand.rounded(context, Brand.CARD, Brand.CARD_RADIUS);
            // On true black a card needs a hairline to stand off the page.
            if (Color.alpha(Brand.CARD_STROKE) != 0) shape.setStroke(Brand.hairline(context) * 2, Brand.CARD_STROKE);
            setBackground(shape);
            setClipToOutline(true);
        }

        /** Adds a row. A divider goes before it, inset to start after the previous row's icon. */
        public Card add(View row) {
            if (getChildCount() > 0) {
                View previous = getChildAt(getChildCount() - 1);
                int inset = previous instanceof RowLayout ? ((RowLayout) previous).inset : Brand.dp(getContext(), 16);
                View line = new View(getContext());
                line.setBackgroundColor(Brand.LINE);
                line.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                LayoutParams layout = new LayoutParams(-1, Brand.hairline(getContext()));
                layout.setMarginStart(inset);
                addView(line, layout);
            }
            addView(row, new LayoutParams(-1, -2));
            return this;
        }

        /** Adds content with the card's 16 dp padding, for text, meters and summaries. */
        public Card padded(View content) {
            int pad = Brand.dp(getContext(), 16);
            FrameLayout frame = new FrameLayout(getContext());
            frame.setPadding(pad, pad, pad, pad);
            frame.addView(content, new FrameLayout.LayoutParams(-1, -2));
            return add(frame);
        }
    }

    /** A new grouped card. */
    public static Card card(Context context) { return new Card(context); }

    // -----------------------------------------------------------------------------------------
    // Rows

    /**
     * A list row: optional leading view, title and subtitle, a value, and trailing accessories.
     * The value sits at the end while title and value fit side by side, and moves under the title
     * when they do not or when the font scale is over 1.3. Titles wrap to 2 lines.
     */
    public static final class RowLayout extends ViewGroup {
        View leading;
        final LinearLayout texts;
        TextView title;
        TextView value;
        final LinearLayout accessory;
        /** Where the divider after this row starts, in px. */
        public int inset;
        boolean stacked;
        private final int gap, accessoryGap;

        RowLayout(Context context) {
            super(context);
            gap = Brand.dp(context, 12);
            accessoryGap = Brand.dp(context, 8);
            texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            addView(texts);
            accessory = new LinearLayout(context);
            accessory.setOrientation(LinearLayout.HORIZONTAL);
            accessory.setGravity(Gravity.CENTER_VERTICAL);
            addView(accessory);
            setMinimumHeight(Brand.dp(context, 52));
            setPadding(Brand.dp(context, 16), Brand.dp(context, 11), Brand.dp(context, 14), Brand.dp(context, 11));
            inset = Brand.dp(context, 16);
        }

        /** The title view. */
        public TextView title() { return title; }

        /** The value view, or null. */
        public TextView value() { return value; }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) width = Brand.dp(getContext(), 360);
            int unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            int inner = width - getPaddingLeft() - getPaddingRight();
            int used = 0, height = 0;
            if (leading != null && leading.getVisibility() != GONE) {
                LayoutParams layout = leading.getLayoutParams();
                leading.measure(spec(layout.width), spec(layout.height));
                used += leading.getMeasuredWidth() + gap;
                height = leading.getMeasuredHeight();
            }
            if (accessory.getChildCount() > 0) {
                accessory.measure(unspecified, unspecified);
                used += accessory.getMeasuredWidth() + accessoryGap;
                height = Math.max(height, accessory.getMeasuredHeight());
            } else {
                accessory.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY));
            }
            int middle = Math.max(0, inner - used);
            boolean hasValue = value != null && value.getVisibility() != GONE && value.getText().length() > 0;
            int valueWidth = 0;
            if (hasValue) {
                value.setMaxLines(1);
                value.measure(unspecified, unspecified);
                valueWidth = value.getMeasuredWidth();
                float titleWidth = title == null ? 0 : title.getPaint().measureText(title.getText().toString());
                stacked = Brand.fontScale(getContext()) > 1.3f || titleWidth + gap + valueWidth > middle;
            } else {
                stacked = false;
            }
            int textBlock;
            if (hasValue && !stacked) {
                texts.measure(MeasureSpec.makeMeasureSpec(Math.max(0, middle - valueWidth - gap), MeasureSpec.EXACTLY), unspecified);
                value.measure(MeasureSpec.makeMeasureSpec(valueWidth, MeasureSpec.EXACTLY), unspecified);
                textBlock = Math.max(texts.getMeasuredHeight(), value.getMeasuredHeight());
            } else {
                texts.measure(MeasureSpec.makeMeasureSpec(middle, MeasureSpec.EXACTLY), unspecified);
                textBlock = texts.getMeasuredHeight();
                if (hasValue) {
                    value.setMaxLines(3);
                    value.measure(MeasureSpec.makeMeasureSpec(middle, MeasureSpec.AT_MOST), unspecified);
                    textBlock += Brand.dp(getContext(), 2) + value.getMeasuredHeight();
                }
            }
            height = Math.max(height, textBlock) + getPaddingTop() + getPaddingBottom();
            setMeasuredDimension(width, Math.max(height, getMinimumHeight()));
        }

        private int spec(int size) {
            return size > 0 ? MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l, height = b - t;
            int x = getPaddingLeft();
            int end = width - getPaddingRight();
            if (leading != null && leading.getVisibility() != GONE) {
                place(leading, x, (height - leading.getMeasuredHeight()) / 2, width);
                x += leading.getMeasuredWidth() + gap;
            }
            if (accessory.getChildCount() > 0) {
                place(accessory, end - accessory.getMeasuredWidth(), (height - accessory.getMeasuredHeight()) / 2, width);
                end -= accessory.getMeasuredWidth() + accessoryGap;
            }
            boolean hasValue = value != null && value.getVisibility() != GONE && value.getText().length() > 0;
            if (hasValue && !stacked) {
                place(texts, x, (height - texts.getMeasuredHeight()) / 2, width);
                place(value, end - value.getMeasuredWidth(), (height - value.getMeasuredHeight()) / 2, width);
            } else {
                int block = texts.getMeasuredHeight() + (hasValue ? Brand.dp(getContext(), 2) + value.getMeasuredHeight() : 0);
                int y = (height - block) / 2;
                place(texts, x, y, width);
                if (hasValue) place(value, x, y + texts.getMeasuredHeight() + Brand.dp(getContext(), 2), width);
            }
        }

        /** Lays a child out at x from the start edge, mirrored for right-to-left. */
        private void place(View child, int x, int y, int width) {
            int w = child.getMeasuredWidth(), h = child.getMeasuredHeight();
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) x = width - x - w;
            child.layout(x, y, x + w, y + h);
        }
    }

    /**
     * Builds a {@link RowLayout}. Every variant in the screen spec is a combination of these
     * calls; {@link Controls} adds the switch, radio and check rows on top. The row is one
     * focusable item whose description joins title, subtitle, value and state.
     */
    public static final class Row {
        private final Context context;
        private final RowLayout row;
        private CharSequence titleText, subtitleText, valueText;
        private int titleColor = Brand.INK, valueColor = Brand.MUTED, subtitleLines = 2;
        private boolean subtitleMono, valueMono, enabled = true, chevron;
        private Runnable click, longClick;
        private final List<String> states = new ArrayList<>();
        private String description, role;
        private Boolean checked;
        private View below;
        private int leadingDp;

        public Row(Context context) {
            this.context = context;
            row = new RowLayout(context);
        }

        /** A 30 dp section tile: a solid colour with a white glyph (ink on the gold developer tile). */
        public Row tile(int icon, int color) {
            return leading(Visuals.sectionTile(context, icon, color, Brand.TILE_ROW), Brand.TILE_ROW);
        }

        /** An applet's own tile, by default 40 dp. */
        public Row applet(String name, String accent, String iconPath, int sizeDp) {
            return leading(Visuals.appletTile(context, name, accent, iconPath, sizeDp, false, false), sizeDp);
        }

        /** A plain 24 dp line icon in a colour. */
        public Row icon(int icon, int color) {
            return leading(Brand.icon(context, icon, color), 24);
        }

        /** A leading status dot; its meaning is added to the row's description. */
        public Row dot(int color, String meaning) {
            if (meaning != null) states.add(meaning);
            return leading(Status.dot(context, color, 10, null), 10);
        }

        /** A drag handle at the start, for reorderable rows. */
        public Row drag() {
            ImageView handle = Brand.icon(context, R.drawable.ns_drag, Brand.FAINT);
            return leading(handle, 20);
        }

        /** Any leading view at a square size in dp. */
        public Row leading(View view, int sizeDp) {
            if (row.leading != null) row.removeView(row.leading);
            row.leading = view;
            leadingDp = sizeDp;
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(view, 0, new ViewGroup.LayoutParams(Brand.dp(context, sizeDp), Brand.dp(context, sizeDp)));
            return this;
        }

        public Row title(CharSequence text) { titleText = text; return this; }

        /** The title in a colour: {@link Brand#ACCENT} for action rows, {@link Brand#DANGER} for destructive ones. */
        public Row titleColor(int color) { titleColor = color; return this; }

        public Row subtitle(CharSequence text) { subtitleText = text; return this; }

        /** The subtitle in mono, for ids, branches and hashes. */
        public Row subtitleMono() { subtitleMono = true; return this; }

        public Row subtitleLines(int lines) { subtitleLines = lines; return this; }

        /** A muted value at the end (or under the title when it does not fit). */
        public Row value(CharSequence text) { valueText = text; return this; }

        public Row valueColor(int color) { valueColor = color; return this; }

        public Row valueMono() { valueMono = true; return this; }

        /** Any trailing view: a pill, a button, a switch. Added in order before the chevron. */
        public Row accessory(View view) {
            if (view == null) return this;
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            if (row.accessory.getChildCount() > 0) layout.setMarginStart(Brand.dp(context, 8));
            row.accessory.addView(view, layout);
            if (view instanceof TextView && !view.isClickable()) states.add(((TextView) view).getText().toString());
            else if (view.getContentDescription() != null && !view.isClickable()) states.add(view.getContentDescription().toString());
            return this;
        }

        /** A trailing pill. */
        public Row pill(String text, Status.Tone tone) {
            return accessory(Status.pill(context, text, tone));
        }

        /** A trailing chevron: the row opens a page. */
        public Row chevron() { chevron = true; return this; }

        /** A trailing check mark, for the selected row in a single-choice list. */
        public Row check(boolean selected) {
            role = "android.widget.RadioButton";
            checked = selected;
            if (selected) accessory(Brand.icon(context, R.drawable.ns_check, Brand.ACCENT));
            return this;
        }

        /** Content under the subtitle, such as a row of pills. */
        public Row below(View view) { below = view; return this; }

        public Row click(Runnable action) { click = action; return this; }

        public Row longClick(Runnable action) { longClick = action; return this; }

        /** A disabled row stays readable; {@code reason} is added to its description. */
        public Row enabled(boolean on, String reason) {
            enabled = on;
            if (!on && reason != null) states.add(reason);
            return this;
        }

        /** Extra state words for the row's spoken description ("update available"). */
        public Row state(String text) { if (text != null) states.add(text); return this; }

        /** The accessibility role and checked state, as the switch and radio rows set them. */
        public Row role(String className, Boolean isChecked) { role = className; checked = isChecked; return this; }

        /** Replaces the joined description. */
        public Row description(String text) { description = text; return this; }

        /** The erasing state: disabled, "Erasing data…" with an inline spinner. */
        public Row erasing() {
            subtitleText = "Erasing data…";
            enabled = false;
            ProgressBar spinner = new ProgressBar(context);
            spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Brand.MUTED));
            int size = Brand.dp(context, 18);
            spinner.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.accessory.addView(spinner, new LinearLayout.LayoutParams(size, size));
            return this;
        }

        /** The incompatible state: greyed, "Can't run on this version of Moksha · needs an update". */
        public Row incompatible() {
            subtitleText = "Can't run on this version of Moksha · needs an update";
            if (row.leading != null) row.leading.setAlpha(0.45f);
            titleColor = Brand.MUTED;
            return this;
        }

        public RowLayout build() {
            TextView title = Brand.text(context, titleText == null ? "" : titleText, Brand.Style.ROW_TITLE, enabled ? titleColor : Brand.FAINT);
            Brand.lines(title, 2);
            row.title = title;
            row.texts.addView(title);
            if (subtitleText != null && subtitleText.length() > 0) {
                TextView subtitle = Brand.text(context, subtitleText, subtitleMono ? Brand.Style.MONO : Brand.Style.SUBTITLE, enabled ? Brand.MUTED : Brand.FAINT);
                Brand.lines(subtitle, subtitleLines);
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
                layout.topMargin = Brand.dp(context, 2);
                row.texts.addView(subtitle, layout);
            }
            if (below != null) {
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
                layout.topMargin = Brand.dp(context, 6);
                row.texts.addView(below, layout);
            }
            if (valueText != null && valueText.length() > 0) {
                TextView value = Brand.text(context, valueText, valueMono ? Brand.Style.MONO : Brand.Style.VALUE, enabled ? valueColor : Brand.FAINT);
                value.setEllipsize(TextUtils.TruncateAt.END);
                row.value = value;
                row.addView(value);
            }
            if (chevron) {
                ImageView arrow = Brand.icon(context, R.drawable.ns_chevron_right, Brand.FAINT);
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, 18), Brand.dp(context, 18));
                if (row.accessory.getChildCount() > 0) layout.setMarginStart(Brand.dp(context, 6));
                row.accessory.addView(arrow, layout);
            }
            if (row.leading != null) row.inset = Brand.dp(context, 16 + leadingDp + 12);
            for (int i = 0; i < row.texts.getChildCount(); i++) {
                row.texts.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            if (row.value != null) row.value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.setContentDescription(description != null ? description : join(titleText, subtitleText, valueText, states));
            row.setEnabled(enabled);
            if (click != null || longClick != null) {
                row.setBackground(Brand.pressable(context, Color.TRANSPARENT, 0, 0));
                if (click != null) row.setOnClickListener(v -> { if (enabled) click.run(); });
                if (longClick != null) row.setOnLongClickListener(v -> { longClick.run(); return true; });
                row.setClickable(enabled);
            } else {
                row.setFocusable(true);
            }
            String className = role;
            Boolean isChecked = checked;
            if (className != null || isChecked != null) {
                row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        if (className != null) info.setClassName(className);
                        if (isChecked != null) {
                            info.setCheckable(true);
                            info.setChecked(isChecked);
                        }
                    }
                });
            }
            return row;
        }
    }

    /** Joins the parts of a row into one spoken description, skipping empty ones. */
    public static String join(CharSequence title, CharSequence subtitle, CharSequence value, List<String> states) {
        StringBuilder text = new StringBuilder();
        for (CharSequence part : new CharSequence[] {title, subtitle, value}) {
            if (part == null || part.length() == 0) continue;
            if (text.length() > 0) text.append(", ");
            text.append(part);
        }
        if (states != null) for (String state : states) {
            if (state == null || state.isEmpty()) continue;
            if (text.length() > 0) text.append(", ");
            text.append(state);
        }
        return text.toString();
    }

    /** A navigation row: section tile, title, value and chevron. {@code tile} 0 for no tile. */
    public static RowLayout nav(Context context, int icon, int tile, String title, String value, Runnable click) {
        Row row = new Row(context).title(title).value(value).chevron().click(click);
        if (icon != 0) row.tile(icon, tile);
        return row.build();
    }

    /** A key-value row; {@code mono} for ids, hashes and versions. */
    public static RowLayout keyValue(Context context, String key, String value, boolean mono) {
        Row row = new Row(context).title(key).value(value);
        if (mono) row.valueMono();
        RowLayout built = row.build();
        built.title().setTextColor(Brand.INK);
        if (built.value() != null) built.value().setTextIsSelectable(false);
        return built;
    }

    /** The compact key-value row in small text, for build details and env lists. */
    public static RowLayout keyValueCompact(Context context, String key, String value, boolean mono) {
        RowLayout row = keyValue(context, key, value, mono);
        Brand.style(row.title(), Brand.Style.SUBTITLE, Brand.MUTED);
        if (row.value() != null) Brand.style(row.value(), mono ? Brand.Style.MONO : Brand.Style.SUBTITLE, Brand.INK);
        row.setMinimumHeight(Brand.dp(context, 36));
        row.setPadding(row.getPaddingLeft(), Brand.dp(context, 7), row.getPaddingRight(), Brand.dp(context, 7));
        return row;
    }

    /** An action-text row: accent text, or red for a destructive action, with an optional value. */
    public static RowLayout action(Context context, String label, boolean danger, String value, Runnable click) {
        return new Row(context).title(label).titleColor(danger ? Brand.DANGER : Brand.ACCENT).value(value).click(click).build();
    }

    /** The add row: a light "+" tile and accent text. */
    public static RowLayout addRow(Context context, String label, Runnable click) {
        return new Row(context).leading(Visuals.plusTile(context, Brand.TILE_ROW, R.drawable.ns_plus), Brand.TILE_ROW)
            .title(label).titleColor(Brand.ACCENT).click(click).build();
    }

    /** A status-dot row: dot, title, subtitle, value. */
    public static RowLayout dotRow(Context context, int color, String meaning, String title, String subtitle, String value, Runnable click) {
        Row row = new Row(context).dot(color, meaning).title(title).subtitle(subtitle).value(value);
        if (click != null) row.chevron().click(click);
        return row.build();
    }

    /** The two-line PR or issue row: repository meta, bold title, mono branch line and pills. */
    public static RowLayout workRow(Context context, String meta, String title, String monoLine, List<View> pills, Runnable click) {
        LinearLayout below = vertical(context);
        Row row = new Row(context).title(title).chevron().click(click);
        if (meta != null) row.state(meta);
        if (monoLine != null) {
            below.addView(Brand.lines(Brand.text(context, monoLine, Brand.Style.MONO, Brand.MUTED), 1));
            row.state(monoLine);
        }
        if (pills != null && !pills.isEmpty()) {
            LinearLayout line = horizontal(context);
            for (View pill : pills) {
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
                layout.setMarginEnd(Brand.dp(context, 6));
                line.addView(pill, layout);
                if (pill instanceof TextView) row.state(((TextView) pill).getText().toString());
            }
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.topMargin = Brand.dp(context, 6);
            below.addView(line, layout);
        }
        if (below.getChildCount() > 0) row.below(below);
        RowLayout built = row.build();
        if (meta != null) {
            TextView line = Brand.lines(Brand.text(context, meta, Brand.Style.SUBTITLE, Brand.MUTED), 1);
            line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            built.texts.addView(line, 0);
            ((LinearLayout.LayoutParams) built.title().getLayoutParams()).topMargin = Brand.dp(context, 2);
        }
        built.title().setTypeface(Brand.manrope(context, 700));
        return built;
    }

    /** A log entry row: level dot, mono time, type pill and the message (2 lines). */
    public static RowLayout logRow(Context context, int dotColor, String level, String time, String type, String message, Runnable click) {
        LinearLayout meta = horizontal(context);
        meta.addView(Brand.text(context, time, Brand.Style.MONO, Brand.MUTED));
        if (type != null) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.setMarginStart(Brand.dp(context, 8));
            meta.addView(Status.typePill(context, type), layout);
        }
        Row row = new Row(context).dot(dotColor, level).title(message).below(meta).click(click);
        if (time != null) row.state(time);
        if (type != null) row.state(type);
        RowLayout built = row.build();
        Brand.style(built.title(), Brand.Style.SUBTITLE, Brand.INK);
        Brand.lines(built.title(), 2);
        built.setMinimumHeight(Brand.dp(context, 56));
        return built;
    }

    // -----------------------------------------------------------------------------------------
    // Hero and quick actions

    /** The hero header: a large centered tile, the title, a muted meta line and an optional pill. */
    public static LinearLayout hero(Context context, View tile, int tileDp, String title, CharSequence meta, View pill) {
        LinearLayout hero = vertical(context);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(Brand.dp(context, 24), Brand.dp(context, 8), Brand.dp(context, 24), Brand.dp(context, 8));
        if (tile != null) {
            tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            hero.addView(tile, new LinearLayout.LayoutParams(Brand.dp(context, tileDp), Brand.dp(context, tileDp)));
        }
        TextView name = Brand.heading(context, title, Brand.Style.HEADLINE);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, Brand.dp(context, 12), 0, 0);
        hero.addView(name);
        if (meta != null) {
            TextView line = Brand.text(context, meta, Brand.Style.SUBTITLE, Brand.MUTED);
            line.setGravity(Gravity.CENTER);
            line.setPadding(0, Brand.dp(context, 4), 0, 0);
            hero.addView(line);
        }
        if (pill != null) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.topMargin = Brand.dp(context, 8);
            hero.addView(pill, layout);
        }
        return hero;
    }

    /** One quick action: an icon over a label. */
    public static final class Action {
        public final int icon;
        public final String label;
        public final Runnable click;
        public final boolean enabled;

        public Action(int icon, String label, Runnable click) { this(icon, label, click, true); }

        public Action(int icon, String label, Runnable click, boolean enabled) {
            this.icon = icon; this.label = label; this.click = click; this.enabled = enabled;
        }
    }

    /** The quick-action grid: equal white cards in one row, each an accent icon over a label. */
    public static LinearLayout quickActions(Context context, Action... actions) {
        LinearLayout grid = horizontal(context);
        grid.setGravity(Gravity.TOP);
        for (int i = 0; i < actions.length; i++) {
            Action action = actions[i];
            LinearLayout cell = vertical(context);
            cell.setGravity(Gravity.CENTER);
            cell.setMinimumHeight(Brand.dp(context, 72));
            cell.setPadding(Brand.dp(context, 4), Brand.dp(context, 12), Brand.dp(context, 4), Brand.dp(context, 10));
            cell.setBackground(Brand.pressable(context, Brand.CARD, Brand.CARD_RADIUS, Brand.CARD_RADIUS));
            int color = action.enabled ? Brand.ACCENT : Brand.FAINT;
            cell.addView(Brand.icon(context, action.icon, color), new LinearLayout.LayoutParams(Brand.dp(context, 22), Brand.dp(context, 22)));
            TextView label = Brand.text(context, action.label, Brand.Style.LABEL, action.enabled ? Brand.INK : Brand.FAINT);
            label.setGravity(Gravity.CENTER);
            Brand.lines(label, 2);
            label.setPadding(0, Brand.dp(context, 6), 0, 0);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            cell.addView(label);
            cell.setContentDescription(action.label);
            cell.setEnabled(action.enabled);
            if (action.click != null) cell.setOnClickListener(v -> action.click.run());
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) layout.setMarginStart(Brand.dp(context, 8));
            grid.addView(cell, layout);
        }
        return grid;
    }

    /** The extended FAB ("+ Add applet"): Cardinal, white text, the only shadow in the app. */
    public static View fab(Context context, int icon, String label, Runnable click) {
        LinearLayout fab = horizontal(context);
        fab.setPadding(Brand.dp(context, 18), 0, Brand.dp(context, 22), 0);
        fab.setMinimumHeight(Brand.dp(context, 52));
        fab.setBackground(Brand.pressable(context, Brand.rounded(context, Brand.ACCENT, 16), 16));
        fab.setElevation(Brand.dp(context, 6));
        if (Build.VERSION.SDK_INT >= 28) {
            fab.setOutlineSpotShadowColor(Brand.alpha(Brand.ACCENT, 0.35f));
            fab.setOutlineAmbientShadowColor(Brand.alpha(Brand.ACCENT, 0.35f));
        }
        if (icon != 0) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, 20), Brand.dp(context, 20));
            layout.setMarginEnd(Brand.dp(context, 8));
            fab.addView(Brand.icon(context, icon, Brand.ON_ACCENT), layout);
        }
        TextView text = Brand.text(context, label, Brand.Style.BUTTON, Brand.ON_ACCENT);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        fab.addView(text);
        fab.setContentDescription(label);
        fab.setOnClickListener(v -> click.run());
        return fab;
    }

    // -----------------------------------------------------------------------------------------
    // Comments, profiles, status line

    /** A comment: avatar, author, optional "bot" pill, time, and the body. */
    public static LinearLayout comment(Context context, String author, boolean bot, String time, CharSequence body) {
        LinearLayout item = horizontal(context);
        item.setGravity(Gravity.TOP);
        item.setPadding(Brand.dp(context, 16), Brand.dp(context, 12), Brand.dp(context, 16), Brand.dp(context, 12));
        String letters = author == null || author.isEmpty() ? "?" : author.replace("@", "").substring(0, 1).toUpperCase();
        View avatar = avatar(context, letters, 28, null, null);
        LinearLayout.LayoutParams avatarLayout = new LinearLayout.LayoutParams(Brand.dp(context, 28), Brand.dp(context, 28));
        avatarLayout.setMarginEnd(Brand.dp(context, 10));
        item.addView(avatar, avatarLayout);
        LinearLayout column = vertical(context);
        LinearLayout head = horizontal(context);
        TextView name = Brand.text(context, author, Brand.Style.BODY_STRONG, Brand.INK);
        head.addView(name);
        if (bot) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.setMarginStart(Brand.dp(context, 6));
            head.addView(Status.pill(context, "bot", Status.Tone.GRAY), layout);
        }
        if (time != null) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.setMarginStart(Brand.dp(context, 8));
            head.addView(Brand.text(context, time, Brand.Style.SUBTITLE, Brand.MUTED), layout);
        }
        column.addView(head);
        TextView text = Brand.text(context, body, Brand.Style.BODY, Brand.INK);
        text.setPadding(0, Brand.dp(context, 4), 0, 0);
        column.addView(text);
        item.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
        item.setFocusable(true);
        item.setContentDescription(join(author, bot ? "bot" : null, time, java.util.Collections.singletonList(body == null ? null : body.toString())));
        return item;
    }

    /**
     * The profile card: avatar, name and subtitle, with nested account tiles (such as GitHub and
     * GitLab) under it.
     */
    public static LinearLayout profile(Context context, String initials, String name, String subtitle, List<View> accounts, Runnable click) {
        LinearLayout card = vertical(context);
        card.setPadding(Brand.dp(context, 16), Brand.dp(context, 16), Brand.dp(context, 16), Brand.dp(context, 16));
        card.setBackground(click == null ? Brand.rounded(context, Brand.CARD, Brand.CARD_RADIUS) : Brand.pressable(context, Brand.CARD, Brand.CARD_RADIUS, Brand.CARD_RADIUS));
        LinearLayout head = horizontal(context);
        head.addView(avatar(context, initials, 52, null, null), new LinearLayout.LayoutParams(Brand.dp(context, 52), Brand.dp(context, 52)));
        LinearLayout texts = vertical(context);
        texts.setPadding(Brand.dp(context, 14), 0, 0, 0);
        texts.addView(Brand.text(context, name, Brand.Style.SHEET_TITLE, Brand.INK));
        if (subtitle != null) texts.addView(Brand.text(context, subtitle, Brand.Style.SUBTITLE, Brand.MUTED));
        head.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        if (click != null) head.addView(Brand.icon(context, R.drawable.ns_chevron_right, Brand.FAINT), new LinearLayout.LayoutParams(Brand.dp(context, 18), Brand.dp(context, 18)));
        card.addView(head);
        if (accounts != null && !accounts.isEmpty()) {
            LinearLayout line = horizontal(context);
            line.setPadding(0, Brand.dp(context, 14), 0, 0);
            for (int i = 0; i < accounts.size(); i++) {
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
                if (i > 0) layout.setMarginStart(Brand.dp(context, 8));
                line.addView(accounts.get(i), layout);
            }
            card.addView(line);
        }
        card.setContentDescription(join(name, subtitle, null, null));
        if (click != null) card.setOnClickListener(v -> click.run());
        return card;
    }

    /** A nested account tile for {@link #profile}: provider, handle and a pill. */
    public static LinearLayout accountTile(Context context, String provider, String handle, View pill) {
        LinearLayout tile = vertical(context);
        tile.setPadding(Brand.dp(context, 12), Brand.dp(context, 10), Brand.dp(context, 12), Brand.dp(context, 10));
        tile.setBackground(Brand.rounded(context, Brand.PAGE, 12));
        tile.addView(Brand.text(context, provider, Brand.Style.SUBTITLE, Brand.MUTED));
        tile.addView(Brand.lines(Brand.text(context, handle, Brand.Style.BODY_STRONG, Brand.INK), 1));
        if (pill != null) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.topMargin = Brand.dp(context, 6);
            tile.addView(pill, layout);
        }
        return tile;
    }

    /** A status line with a small spinner, such as "Checking github.com…". */
    public static LinearLayout spinnerLine(Context context, String text) {
        LinearLayout line = horizontal(context);
        line.setPadding(Brand.dp(context, 16), Brand.dp(context, 10), Brand.dp(context, 16), Brand.dp(context, 10));
        ProgressBar spinner = new ProgressBar(context);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Brand.ACCENT));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, 18), Brand.dp(context, 18));
        layout.setMarginEnd(Brand.dp(context, 10));
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(spinner, layout);
        line.addView(Brand.text(context, text, Brand.Style.SUBTITLE, Brand.MUTED), new LinearLayout.LayoutParams(0, -2, 1));
        line.setFocusable(true);
        line.setContentDescription(text);
        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return line;
    }

    // -----------------------------------------------------------------------------------------
    // States (PRD 8.6)

    /** The empty state: a centred icon, title, body and one action (label null for none). */
    public static LinearLayout empty(Context context, int icon, String title, String body, String action, Runnable click) {
        LinearLayout column = vertical(context);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(Brand.dp(context, 32), Brand.dp(context, 40), Brand.dp(context, 32), Brand.dp(context, 24));
        if (icon != 0) {
            FrameLayout circle = new FrameLayout(context);
            circle.setBackground(Brand.oval(Brand.ACCENT_TINT));
            circle.addView(Brand.icon(context, icon, Brand.ACCENT), new FrameLayout.LayoutParams(Brand.dp(context, 28), Brand.dp(context, 28), Gravity.CENTER));
            column.addView(circle, new LinearLayout.LayoutParams(Brand.dp(context, 64), Brand.dp(context, 64)));
        }
        TextView heading = Brand.heading(context, title, Brand.Style.SHEET_TITLE);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, Brand.dp(context, 14), 0, 0);
        column.addView(heading);
        if (body != null) {
            TextView text = Brand.text(context, body, Brand.Style.BODY, Brand.MUTED);
            text.setGravity(Gravity.CENTER);
            text.setPadding(0, Brand.dp(context, 6), 0, 0);
            column.addView(text);
        }
        if (action != null && click != null) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.topMargin = Brand.dp(context, 18);
            column.addView(Controls.secondary(context, action, click), layout);
        }
        return column;
    }

    /** The loading state: a card of skeleton rows shaped like icon rows. No spinner. */
    public static Card loading(Context context, int rows) {
        Card card = new Card(context);
        for (int i = 0; i < rows; i++) {
            LinearLayout row = horizontal(context);
            row.setPadding(Brand.dp(context, 16), Brand.dp(context, 14), Brand.dp(context, 16), Brand.dp(context, 14));
            View tile = new View(context);
            tile.setBackground(Brand.rounded(context, Brand.SKELETON, Brand.TILE_ROW_RADIUS));
            row.addView(tile, new LinearLayout.LayoutParams(Brand.dp(context, Brand.TILE_ROW), Brand.dp(context, Brand.TILE_ROW)));
            LinearLayout bars = vertical(context);
            bars.setPadding(Brand.dp(context, 12), 0, 0, 0);
            View first = new View(context);
            first.setBackground(Brand.rounded(context, Brand.SKELETON, 6));
            bars.addView(first, new LinearLayout.LayoutParams(Brand.dp(context, 140 + (i % 3) * 24), Brand.dp(context, 12)));
            View second = new View(context);
            second.setBackground(Brand.rounded(context, Brand.SKELETON, 6));
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(Brand.dp(context, 90 + (i % 2) * 30), Brand.dp(context, 10));
            layout.topMargin = Brand.dp(context, 8);
            bars.addView(second, layout);
            row.addView(bars, new LinearLayout.LayoutParams(0, -2, 1));
            card.add(row);
        }
        card.setContentDescription("Loading");
        card.setFocusable(true);
        return card;
    }

    /** The error state: a red note with the translated cause and "Try again". */
    public static LinearLayout error(Context context, String cause, Runnable retry) {
        LinearLayout column = vertical(context);
        column.addView(Status.note(context, Status.Note.ERROR, "Something went wrong.", cause));
        if (retry != null) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
            layout.topMargin = Brand.dp(context, 10);
            column.addView(Controls.small(context, "Try again", retry), layout);
        }
        return column;
    }

    /** The offline state: a gray note with the cached age ("Showing what was saved 2 h ago"). */
    public static LinearLayout offline(Context context, String cachedAge) {
        return Status.note(context, Status.Note.GRAY, R.drawable.ns_globe, "You're offline.",
            cachedAge == null ? "Showing saved information." : "Showing what was saved " + cachedAge + ".");
    }

    /** The rate-limited state: an amber note with the reset time. */
    public static LinearLayout rateLimited(Context context, String resetTime) {
        return Status.note(context, Status.Note.WARN, R.drawable.ns_clock, "GitHub limit reached.",
            resetTime == null ? "Try again in a few minutes." : "It resets at " + resetTime + ".");
    }

    // -----------------------------------------------------------------------------------------
    // Helpers

    public static LinearLayout horizontal(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    public static LinearLayout vertical(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    /** A fixed vertical gap. */
    public static View space(Context context, int heightDp) {
        View space = new View(context);
        space.setLayoutParams(new LinearLayout.LayoutParams(1, Brand.dp(context, heightDp)));
        space.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return space;
    }

    /** Copies text to the clipboard; Android 13+ shows its own confirmation. */
    public static void copy(Context context, String label, String value) {
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value));
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show();
    }

    /** A gradient drawable helper for callers that build their own surfaces. */
    static GradientDrawable stroke(Context context, int fill, int stroke, float radiusDp) {
        GradientDrawable shape = Brand.rounded(context, fill, radiusDp);
        shape.setStroke(Math.max(1, Brand.dp(context, 1)), stroke);
        return shape;
    }
}
