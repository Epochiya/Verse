package com.epochiya.verse.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One screen: address bar, browser buttons, tabs, a touchpad for the pointer, and typing into the page. */
public class MainActivity extends Activity implements VerseLink.Listener {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int BG = 0xFF0F0F14, SURFACE = 0xFF1C1B24, TEXT = 0xFFE8E6F0, MUTED = 0xFF9A97A8, ACCENT = 0xFFFB923C;

    private SharedPreferences prefs;
    private VerseLink link;
    private float density;
    private TextView status, banner, shield;
    private View dot;
    private EditText address, typeField;
    private LinearLayout tabStrip;
    private boolean scanning;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("remote", MODE_PRIVATE);
        density = getResources().getDisplayMetrics().density;
        link = new VerseLink(this, this);
        build();
        String host = prefs.getString("host", null);
        if (host != null) link.connect(host);
        else scan();
    }

    @Override
    protected void onResume() {
        super.onResume();
        VerseLink.State s = link.state();
        if ((s == VerseLink.State.FAILED || s == VerseLink.State.DISCONNECTED) && prefs.getString("host", null) != null) {
            link.connect(prefs.getString("host", null));
        }
    }

    @Override
    protected void onDestroy() {
        link.disconnect();
        super.onDestroy();
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    private GradientDrawable shape(int color, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(r));
        return d;
    }

    private RippleDrawable pressable(int color, float r) {
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape(color, r), shape(Color.WHITE, r));
    }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private ImageView button(int icon, String label, Runnable action) {
        ImageView b = new ImageView(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(TEXT));
        b.setPadding(dp(13), dp(13), dp(13), dp(13));
        b.setBackground(pressable(SURFACE, 24));
        b.setContentDescription(label);
        b.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        return b;
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(16);
        e.setSingleLine();
        e.setBackground(shape(SURFACE, 22));
        e.setPadding(dp(18), dp(14), dp(18), dp(14));
        return e;
    }

    private void build() {
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(12), dp(16), dp(14));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(10), dp(16), dp(10));
        top.setBackground(pressable(SURFACE, 22));
        top.setOnClickListener(v -> showDevices());
        dot = new View(this);
        top.addView(dot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        status = text(15, TEXT, true);
        status.setPadding(dp(10), 0, 0, 0);
        top.addView(status, new LinearLayout.LayoutParams(0, WRAP, 1f));
        shield = text(14, ACCENT, true);
        top.addView(shield);
        root.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));

        banner = text(14, BG, true);
        banner.setBackground(shape(ACCENT, 16));
        banner.setPadding(dp(16), dp(12), dp(16), dp(12));
        banner.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, WRAP);
        blp.topMargin = dp(10);
        root.addView(banner, blp);

        address = field("Search privately or type an address");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setSelectAllOnFocus(true);
        address.setOnEditorActionListener((v, id, e) -> {
            link.go(address.getText().toString());
            address.clearFocus();
            hideKeyboard(address);
            return true;
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH, WRAP);
        alp.topMargin = dp(12);
        root.addView(address, alp);

        LinearLayout nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER);
        nav.addView(button(R.drawable.ic_back, "Back", () -> link.nav("back")), navLp());
        nav.addView(button(R.drawable.ic_forward, "Forward", () -> link.nav("forward")), navLp());
        nav.addView(button(R.drawable.ic_refresh, "Reload", () -> link.nav("reload")), navLp());
        nav.addView(button(R.drawable.ic_home, "Home", () -> link.nav("home")), navLp());
        nav.addView(button(R.drawable.ic_shield, "Shields for this site", () -> link.nav("shields")), navLp());
        nav.addView(button(R.drawable.ic_add, "New tab", () -> link.nav("newtab")), navLp());
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(MATCH, dp(52));
        nlp.topMargin = dp(12);
        root.addView(nav, nlp);

        HorizontalScrollView tabsScroll = new HorizontalScrollView(this);
        tabsScroll.setHorizontalScrollBarEnabled(false);
        tabStrip = new LinearLayout(this);
        tabsScroll.addView(tabStrip);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        tlp.topMargin = dp(12);
        root.addView(tabsScroll, tlp);

        PadView pad = new PadView(this, link, SURFACE, ACCENT);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, 0, 1f);
        plp.topMargin = dp(12);
        root.addView(pad, plp);

        LinearLayout typeRow = new LinearLayout(this);
        typeRow.setGravity(Gravity.CENTER_VERTICAL);
        typeField = field("Type into the page…");
        typeField.setImeOptions(EditorInfo.IME_ACTION_SEND);
        typeField.setOnEditorActionListener((v, id, e) -> {
            sendTyped(true);
            return true;
        });
        typeRow.addView(typeField, new LinearLayout.LayoutParams(0, WRAP, 1f));
        ImageView enter = button(R.drawable.ic_keyboard, "Send text and press Enter", () -> sendTyped(true));
        enter.setImageTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(dp(52), dp(52));
        elp.leftMargin = dp(10);
        typeRow.addView(enter, elp);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        rlp.topMargin = dp(12);
        root.addView(typeRow, rlp);

        setContentView(root);
        onLinkState(link.state(), "");
    }

    private LinearLayout.LayoutParams navLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, MATCH, 1f);
        lp.leftMargin = lp.rightMargin = dp(4);
        return lp;
    }

    private void sendTyped(boolean enter) {
        String s = typeField.getText().toString();
        if (!s.isEmpty()) link.type(s);
        if (enter) link.key(KeyEvent.KEYCODE_ENTER);
        typeField.setText("");
    }

    private void hideKeyboard(View v) {
        android.view.inputmethod.InputMethodManager imm = getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    // ---------- link callbacks ----------

    @Override
    public void onLinkState(VerseLink.State state, String detail) {
        if (status == null) return;
        int color;
        String label;
        String message = null;
        switch (state) {
            case CONNECTED:
                color = 0xFF34D399;
                label = "Verse · " + link.host();
                prefs.edit().putString("host", link.host()).apply();
                break;
            case CONNECTING:
                color = 0xFFFBBF24;
                label = "Connecting…";
                break;
            case APPROVAL:
                color = 0xFFFBBF24;
                label = "Waiting for TV…";
                message = "Look at your TV: tick \"Always allow\", then press OK.";
                break;
            case FAILED:
                color = 0xFFFB7185;
                label = "Not connected";
                message = detail + "  Tap the status to retry or pick a TV.";
                break;
            default:
                color = MUTED;
                label = "No TV · tap to connect";
        }
        dot.setBackground(shape(color, 5));
        status.setText(label);
        if (state != VerseLink.State.CONNECTED) shield.setText("");
        banner.setText(message);
        banner.setVisibility(message == null ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onBrowserState(JSONObject s) {
        if (!address.hasFocus()) address.setText(s.optString("url"));
        shield.setText(s.optBoolean("shields", true) ? "🛡 " + s.optInt("blocked") : "Shields off");
        tabStrip.removeAllViews();
        JSONArray tabs = s.optJSONArray("tabs");
        if (tabs == null) return;
        for (int i = 0; i < tabs.length(); i++) {
            JSONObject t = tabs.optJSONObject(i);
            if (t == null) continue;
            final int index = i;
            TextView chip = text(13, t.optBoolean("active") ? BG : TEXT, true);
            String title = t.optString("title", "Tab");
            chip.setText(title.length() > 28 ? title.substring(0, 27) + "…" : title);
            chip.setSingleLine();
            chip.setPadding(dp(14), dp(9), dp(14), dp(9));
            chip.setBackground(pressable(t.optBoolean("active") ? ACCENT : SURFACE, 18));
            chip.setOnClickListener(v -> link.tab(index));
            chip.setOnLongClickListener(v -> {
                link.tab(index);
                link.nav("closetab");
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
            lp.rightMargin = dp(8);
            tabStrip.addView(chip, lp);
        }
    }

    // ---------- devices ----------

    private void showDevices() {
        String host = prefs.getString("host", null);
        List<String> options = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (host != null) {
            options.add("Connect to " + host);
            actions.add(() -> link.connect(host));
        }
        options.add("Find TVs on this network");
        actions.add(this::scan);
        options.add("Enter the TV's IP address");
        actions.add(this::enterIp);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Your TV")
                .setItems(options.toArray(new String[0]), (d, w) -> actions.get(w).run())
                .show();
    }

    private void connectTo(String host) {
        prefs.edit().putString("host", host).apply();
        link.connect(host);
    }

    private void scan() {
        if (scanning) return;
        scanning = true;
        status.setText("Looking for TVs…");
        final List<String> found = new ArrayList<>();
        Discovery.scan(new Discovery.Callback() {
            @Override
            public void onFound(String host) {
                found.add(host);
            }

            @Override
            public void onDone() {
                scanning = false;
                onLinkState(link.state(), "");
                if (found.isEmpty()) {
                    enterIp();
                } else if (found.size() == 1) {
                    connectTo(found.get(0));
                } else {
                    new AlertDialog.Builder(MainActivity.this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("Pick your TV")
                            .setItems(found.toArray(new String[0]), (d, w) -> connectTo(found.get(w)))
                            .show();
                }
            }
        });
    }

    private void enterIp() {
        EditText input = new EditText(this);
        input.setHint("192.168.1.50");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        String host = prefs.getString("host", null);
        if (host != null) input.setText(host);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(24), dp(8), dp(24), 0);
        wrap.addView(input);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("TV's IP address")
                .setMessage("On the TV: Settings → Network & Internet → your network.")
                .setView(wrap)
                .setPositiveButton("Connect", (d, w) -> {
                    String h = input.getText().toString().trim();
                    if (!h.isEmpty()) connectTo(h);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
