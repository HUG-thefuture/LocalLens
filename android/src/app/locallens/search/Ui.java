package app.locallens.search;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int PINE = 0xff143c34;
    static final int MINT = 0xffe4f5eb;
    static final int LIME = 0xffb8f872;
    static final int MUTED = 0xff55716a;
    static final int PAPER = 0xfff8faf5;
    static final int WHITE = 0xffffffff;
    static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final Context context;

    Ui(Context context) {
        this.context = context;
    }

    int dp(int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    LinearLayout box(boolean column) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(column ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        box.setGravity(column ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL);
        return box;
    }

    void inset(View v, int x, int y) {
        v.setPadding(dp(x), dp(y), dp(x), dp(y));
    }

    LinearLayout.LayoutParams params(int width, int height, int start, int top, int end, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, height);
        p.setMargins(dp(start), dp(top), dp(end), dp(bottom));
        return p;
    }

    LinearLayout.LayoutParams flex() {
        return new LinearLayout.LayoutParams(0, WRAP, 1);
    }

    GradientDrawable surface(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(radius));
        d.setColor(color);
        return d;
    }

    RippleDrawable touch(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(color == PINE ? 0x38ffffff : 0x22143c34),
                surface(color, radius), surface(WHITE, radius));
    }

    TextView label(String text, int size, int color, boolean bold) {
        TextView v = new TextView(context);
        v.setText(text);
        v.setTextColor(color);
        v.setTextSize(size);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    TextView button(String text, int foreground, int background, View.OnClickListener listener) {
        TextView v = label(text, 14, foreground, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(44));
        inset(v, 14, 6);
        v.setBackground(touch(background, 16));
        v.setFocusable(true);
        v.setOnClickListener(listener);
        return v;
    }
}
