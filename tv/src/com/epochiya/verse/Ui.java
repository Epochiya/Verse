package com.epochiya.verse;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.widget.ImageView;
import android.widget.TextView;

/** Shared look for the TV screens: dark surfaces, accent focus states, large readable text. */
final class Ui {
    static final int BG = 0xFF0F0F14;
    static final int SURFACE = 0xFF1C1B24;
    static final int TEXT = 0xFFE8E6F0;
    static final int MUTED = 0xFF9A97A8;

    final Context context;
    final int accent;
    private final float density;

    Ui(Context context, Prefs prefs) {
        this.context = context;
        this.accent = prefs.accent();
        this.density = context.getResources().getDisplayMetrics().density;
    }

    int dp(float v) {
        return Math.round(v * density);
    }

    GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    StateListDrawable focusable(float radiusDp, int normal) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, round(accent, radiusDp));
        s.addState(new int[]{android.R.attr.state_pressed}, round(accent, radiusDp));
        s.addState(new int[0], round(normal, radiusDp));
        return s;
    }

    ColorStateList focusTint(int normal) {
        return new ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{BG, normal});
    }

    TextView text(float sp, int color, boolean medium) {
        TextView t = new TextView(context);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (medium) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    ImageView iconButton(int res, String label) {
        ImageView b = new ImageView(context);
        b.setImageResource(res);
        b.setImageTintList(focusTint(TEXT));
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int p = dp(10);
        b.setPadding(p, p, p, p);
        b.setBackground(focusable(22, Color.TRANSPARENT));
        b.setFocusable(true);
        b.setClickable(true);
        b.setContentDescription(label);
        return b;
    }

    TextView chip(String label) {
        TextView t = text(15, TEXT, true);
        t.setText(label);
        t.setPadding(dp(16), dp(9), dp(16), dp(9));
        t.setBackground(focusable(20, SURFACE));
        t.setTextColor(focusTint(TEXT));
        t.setFocusable(true);
        t.setClickable(true);
        return t;
    }
}
