package applet;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import applet.android.R;

/** The app's colours, text and controls. Change them here to give the app its own look. */
final class Kit {
    final int paper, surface, ink, muted, accent, onAccent;
    private final ComponentActivity activity;
    private final float density;

    Kit(ComponentActivity activity) {
        this.activity = activity;
        density = activity.getResources().getDisplayMetrics().density;
        boolean dark = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        paper = dark ? 0xff15181d : 0xfffbf7ef;
        surface = dark ? 0xff262b33 : 0xfff0ebe4;
        ink = dark ? 0xffe9eaed : 0xff1e1419;
        muted = dark ? 0xff9da3ae : 0xff5e5157;
        accent = dark ? 0xffefa37f : 0xff5e1a14;
        onAccent = dark ? 0xff2a120a : 0xffffffff;
        SystemBarStyle bars = dark ? SystemBarStyle.dark(Color.TRANSPARENT)
            : SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT);
        EdgeToEdge.enable(activity, bars, bars);
    }

    int dp(float value) { return Math.round(value * density); }

    /** Holds the screen's content in the centre. */
    LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        column.setPadding(dp(24), dp(24), dp(24), dp(24));
        return column;
    }

    /** Scrolls when the content is too tall, and keeps it clear of the status bar, navigation bar and cutouts. */
    View scroll(LinearLayout content, View gear) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setBackgroundColor(paper);
        scroll.setFillViewport(true);
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout screen = new LinearLayout(activity);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(paper);
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(-2, -2);
        action.gravity = Gravity.END;
        action.setMarginEnd(dp(12));
        screen.addView(gear, action);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        ViewCompat.setOnApplyWindowInsetsListener(screen, (view, insets) -> {
            var edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return insets;
        });
        return screen;
    }

    /** The Moksha logo. Put your own drawable here. Start the returned animation to spin it. */
    ObjectAnimator logo(LinearLayout parent, int size) {
        ImageView logo = new ImageView(activity);
        logo.setImageResource(R.drawable.moksha_logo);
        logo.setColorFilter(accent);
        parent.addView(logo, new LinearLayout.LayoutParams(dp(size), dp(size)));
        ObjectAnimator spin = ObjectAnimator.ofFloat(logo, View.ROTATION, 0f, 360f);
        spin.setDuration(12_000);
        spin.setInterpolator(new LinearInterpolator());
        spin.setRepeatCount(ValueAnimator.INFINITE);
        return spin;
    }

    TextView text(LinearLayout parent, CharSequence value, int size, int color, int gap) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(0, 1.2f);
        view.setGravity(Gravity.CENTER);
        add(parent, view, gap);
        return view;
    }

    TextView heading(LinearLayout parent, String value, int size) {
        TextView view = text(parent, value, size, ink, 32);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        ViewCompat.setAccessibilityHeading(view, true);
        return view;
    }

    /** A line of quiet text that ends in a link. It does nothing until enable gives it an action. */
    TextView link(LinearLayout parent, String before, String link) {
        SpannableString line = new SpannableString(before + link);
        line.setSpan(new ForegroundColorSpan(accent), before.length(), line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView view = text(parent, line, 16, muted, 4);
        view.setMinHeight(dp(48));
        return view;
    }

    /** The screen's button. It stays grey until enable gives it an action. */
    TextView button(LinearLayout parent, String label) {
        Button button = new Button(activity);
        button.setText(label);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setStateListAnimator(null);
        button.setMinHeight(dp(48));
        button.setPadding(dp(18), dp(12), dp(18), dp(12));
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        button.setTextColor(new ColorStateList(states, new int[]{muted, onAccent}));
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(14));
        shape.setColor(new ColorStateList(states, new int[]{surface, accent}));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33808080), shape, null));
        button.setEnabled(false);
        add(parent, button, 12);
        return button;
    }

    void enable(View view, Runnable action) {
        view.setEnabled(true);
        view.setOnClickListener(tapped -> action.run());
    }

    private void add(LinearLayout parent, View view, int gap) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, -2);
        layout.topMargin = dp(gap);
        parent.addView(view, layout);
    }
}
