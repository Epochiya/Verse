package com.epochiya.verse;

import android.app.Activity;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.NumberFormat;

/** D-pad friendly settings: OK steps through a row's values; actions run straight away. */
public class SettingsActivity extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private Prefs prefs;
    private LinearLayout list;
    private int rows, focus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        setContentView(scroll);
        build();
    }

    private void build() {
        Ui ui = new Ui(this, prefs);
        list.removeAllViews();
        rows = 0;
        int side = ui.dp(150);
        list.setPadding(side, ui.dp(36), side, ui.dp(40));

        TextView title = ui.text(32, Ui.TEXT, false);
        title.setText("Verse settings");
        list.addView(title);

        section(ui, "Privacy");
        option(ui, "Cookies", Prefs.COOKIES, Prefs.COOKIE_NAMES);
        option(ui, "Clear cookies and site data on exit", Prefs.CLEAR_ON_EXIT, Prefs.ON_OFF);
        option(ui, "Block redirects and pop-ups pages start on their own", Prefs.REDIRECT_SHIELD, Prefs.ON_OFF);
        option(ui, "Hide ad spaces and cookie banners", Prefs.COSMETIC, Prefs.COSMETIC_NAMES);
        option(ui, "JavaScript", Prefs.JAVASCRIPT, Prefs.ON_OFF);
        Blocker b = Blocker.get(this);
        String status = b.isUpdating() ? "Updating…" : NumberFormat.getIntegerInstance().format(b.ruleCount()) + " rules"
                + (b.lastUpdated() > 0 ? " · " + DateUtils.getRelativeTimeSpanString(b.lastUpdated()) : "");
        action(ui, "Update filter lists now", status, () -> {
            new Thread(() -> {
                Blocker.get(this).update(true);
                runOnUiThread(this::build);
            }).start();
            Toast.makeText(this, "Updating filter lists…", Toast.LENGTH_SHORT).show();
        });
        action(ui, "Clear cookies and site data now", "", () -> {
            BrowserActivity.clearBrowsingData();
            new WebView(this).clearCache(true);
            Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show();
        });
        int exceptions = prefs.shieldsOff().size();
        action(ui, "Sites with Shields off", exceptions == 0 ? "None" : exceptions + " · OK to reset", () -> {
            prefs.clearShieldExceptions();
            build();
        });

        section(ui, "Browsing");
        option(ui, "Search engine", Prefs.SEARCH, Prefs.SEARCH_NAMES);
        option(ui, "Sites", Prefs.SITE_MODE, Prefs.SITE_MODE_NAMES);
        option(ui, "Text size", Prefs.TEXT_SIZE, Prefs.TEXT_SIZE_NAMES);
        option(ui, "Pointer speed", Prefs.CURSOR_SPEED, Prefs.CURSOR_SPEED_NAMES);

        section(ui, "Look");
        option(ui, "Accent color", Prefs.ACCENT, Prefs.ACCENT_NAMES);

        TextView about = ui.text(15, Ui.MUTED, false);
        about.setText("Verse blocks ads, trackers, malware and phishing with EasyList, EasyPrivacy, uBlock Origin's lists, "
                + "Peter Lowe's list, URLhaus and EasyList Cookie, updated every few days. It sends Do Not Track and Global "
                + "Privacy Control, turns off Google Safe Browsing (which reports the sites you visit), and never asks for "
                + "your location, camera or microphone.\n\nRemote: on the TV, hold Up at the top of a page or press Menu to "
                + "reach the toolbar.");
        about.setPadding(ui.dp(4), ui.dp(24), ui.dp(4), 0);
        list.addView(about);

        View target = list.findViewWithTag("row" + focus);
        if (target != null) target.post(target::requestFocus);
    }

    private void section(Ui ui, String name) {
        TextView t = ui.text(14, ui.accent, true);
        t.setText(name.toUpperCase());
        t.setLetterSpacing(0.1f);
        t.setPadding(ui.dp(4), ui.dp(26), 0, ui.dp(8));
        list.addView(t);
    }

    private void option(Ui ui, String name, String key, String[] values) {
        row(ui, name, values[prefs.get(key) % values.length], () -> prefs.cycle(key, values.length));
    }

    private void action(Ui ui, String name, String value, Runnable run) {
        row(ui, name, value, run);
    }

    private void row(Ui ui, String name, String value, Runnable run) {
        final int index = rows++;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setClickable(true);
        row.setTag("row" + index);
        row.setBackground(ui.focusable(16, Ui.SURFACE));
        row.setPadding(ui.dp(22), ui.dp(15), ui.dp(22), ui.dp(15));
        row.setContentDescription(name + ": " + value);
        TextView label = ui.text(18, Ui.TEXT, false);
        label.setText(name);
        label.setDuplicateParentStateEnabled(true);
        label.setTextColor(ui.focusTint(Ui.TEXT));
        row.addView(label, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView current = ui.text(16, ui.accent, true);
        current.setText(value);
        current.setDuplicateParentStateEnabled(true);
        current.setTextColor(ui.focusTint(ui.accent));
        row.addView(current);
        row.setOnClickListener(v -> {
            focus = index;
            run.run();
            build();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = ui.dp(8);
        list.addView(row, lp);
    }
}
