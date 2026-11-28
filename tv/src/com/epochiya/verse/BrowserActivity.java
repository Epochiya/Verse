package com.epochiya.verse;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The browser window. Two modes: browsing (the remote drives the pointer over the page) and the toolbar
 * (the remote moves focus between buttons). Up at the top of a page, or Menu, goes to the toolbar;
 * Down from the toolbar goes back to the page.
 */
public class BrowserActivity extends Activity implements Tab.Host, RemoteServer.Commands {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MAX_TABS = 6;

    private Prefs prefs;
    private Ui ui;
    private final List<Tab> tabs = new ArrayList<>();
    private Tab current;
    private int builtRev;

    private LinearLayout toolbar;
    private EditText address;
    private TextView shield, tabCount;
    private ProgressBar progress;
    private FrameLayout pageArea;
    private LinearLayout notice;
    private TextView noticeText;
    private TextView noticeGo;
    private String noticeUrl;
    private boolean browsing = true;
    private boolean editing;
    private RemoteServer remote;
    private FrameLayout root;
    private View fullView;
    private WebChromeClient.CustomViewCallback fullCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        Blocker.get(this);
        remote = new RemoteServer(this);
        buildUi();
        Uri data = getIntent().getData();
        newTab(data != null ? data.toString() : null);
        remote.start();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Uri data = intent.getData();
        if (data != null) newTab(data.toString());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.rev() != builtRev) {
            builtRev = prefs.rev();
            applyTheme();
            for (Tab t : tabs) t.applySettings();
            if (current != null && current.isHome()) current.showHome();
        }
        for (Tab t : tabs) t.web.onResume();
    }

    @Override
    protected void onPause() {
        for (Tab t : tabs) t.web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        remote.stop();
        for (Tab t : tabs) t.destroy();
        tabs.clear();
        if (prefs.on(Prefs.CLEAR_ON_EXIT)) clearBrowsingData();
        super.onDestroy();
    }

    static void clearBrowsingData() {
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        WebStorage.getInstance().deleteAllData();
    }

    // ---------- UI ----------

    private void buildUi() {
        ui = new Ui(this, prefs);
        builtRev = prefs.rev();
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        toolbar.addView(tool(R.drawable.ic_back, "Back", v -> back()), square());
        toolbar.addView(tool(R.drawable.ic_forward, "Forward", v -> {
            if (current.web.canGoForward()) current.web.goForward();
        }), square());
        toolbar.addView(tool(R.drawable.ic_refresh, "Reload", v -> current.web.reload()), square());
        toolbar.addView(tool(R.drawable.ic_home, "Home", v -> current.showHome()), square());

        address = new EditText(this);
        address.setSingleLine();
        address.setTextSize(17);
        address.setTextColor(Ui.TEXT);
        address.setHintTextColor(Ui.MUTED);
        address.setHint("Search privately or type a web address");
        address.setSelectAllOnFocus(true);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        address.setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(10));
        address.setOnEditorActionListener((v, id, e) -> {
            editing = false;
            String target = prefs.toUrl(address.getText().toString());
            if (target != null) {
                current.load(target);
                enterBrowsing();
            }
            return true;
        });
        // On a TV the address bar acts like a button until OK is pressed; arrows move between controls.
        address.setShowSoftInputOnFocus(false);
        address.setOnKeyListener((v, code, e) -> {
            if (editing || e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                editing = true;
                InputMethodManager imm = getSystemService(InputMethodManager.class);
                if (imm != null) imm.showSoftInput(address, InputMethodManager.SHOW_FORCED);
                return true;
            }
            int dir = code == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : code == KeyEvent.KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT : 0;
            if (dir != 0) {
                View next = address.focusSearch(dir);
                if (next != null) next.requestFocus();
                return true;
            }
            return false;
        });
        address.setOnFocusChangeListener((v, has) -> {
            if (!has) editing = false;
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, ui.dp(48), 1f);
        alp.leftMargin = alp.rightMargin = ui.dp(10);
        toolbar.addView(address, alp);

        shield = ui.chip("Shields");
        shield.setOnClickListener(v -> showShields());
        toolbar.addView(shield, chipLp());
        tabCount = ui.chip("1");
        tabCount.setContentDescription("Tabs");
        tabCount.setOnClickListener(v -> showTabs());
        toolbar.addView(tabCount, chipLp());
        toolbar.addView(tool(R.drawable.ic_tune, "Settings",
                v -> startActivity(new Intent(this, SettingsActivity.class))), square());
        column.addView(toolbar, new LinearLayout.LayoutParams(MATCH, WRAP));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        column.addView(progress, new LinearLayout.LayoutParams(MATCH, ui.dp(3)));

        pageArea = new FrameLayout(this);
        pageArea.setFocusable(false);
        column.addView(pageArea, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        root.addView(column, new FrameLayout.LayoutParams(MATCH, MATCH));

        notice = new LinearLayout(this);
        notice.setGravity(Gravity.CENTER_VERTICAL);
        notice.setPadding(ui.dp(22), ui.dp(14), ui.dp(14), ui.dp(14));
        noticeText = ui.text(16, Ui.TEXT, false);
        notice.addView(noticeText, new LinearLayout.LayoutParams(0, WRAP, 1f));
        noticeGo = ui.chip("Go anyway");
        noticeGo.setOnClickListener(v -> {
            hideNotice();
            if (noticeUrl != null) current.load(noticeUrl);
        });
        notice.addView(noticeGo, chipLp());
        TextView stay = ui.chip("Stay here");
        stay.setOnClickListener(v -> hideNotice());
        notice.addView(stay, chipLp());
        notice.setVisibility(View.GONE);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        nlp.setMargins(ui.dp(40), 0, ui.dp(40), ui.dp(28));
        root.addView(notice, nlp);

        setContentView(root);
        applyTheme();
    }

    private void applyTheme() {
        ui = new Ui(this, prefs);
        address.setBackground(ui.focusable(24, Ui.SURFACE));
        notice.setBackground(ui.round(0xFF2A1F1A, 18));
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.accent));
        for (int i = 0; i < toolbar.getChildCount(); i++) {
            View v = toolbar.getChildAt(i);
            if (v instanceof ImageView) v.setBackground(ui.focusable(22, 0));
            else if (v instanceof TextView && v != address) v.setBackground(ui.focusable(20, Ui.SURFACE));
        }
    }

    private ImageView tool(int icon, String label, View.OnClickListener l) {
        ImageView b = ui.iconButton(icon, label);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams square() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(46), ui.dp(46));
        lp.rightMargin = ui.dp(4);
        return lp;
    }

    private LinearLayout.LayoutParams chipLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, WRAP);
        lp.leftMargin = ui.dp(8);
        return lp;
    }

    // ---------- tabs ----------

    private Tab newTab(String url) {
        if (tabs.size() >= MAX_TABS) {
            Tab oldest = tabs.remove(0);
            oldest.destroy();
        }
        Tab t = new Tab(this, prefs, this);
        tabs.add(t);
        select(t);
        if (url == null) t.showHome();
        else t.load(url);
        return t;
    }

    private void select(Tab t) {
        if (current != null) {
            pageArea.removeView(current.web);
            current.web.onPause();
        }
        current = t;
        pageArea.addView(t.web, new FrameLayout.LayoutParams(MATCH, MATCH));
        t.web.onResume();
        enterBrowsing();
        onTabChanged(t);
    }

    private void closeTab(Tab t) {
        int i = tabs.indexOf(t);
        if (i < 0) return;
        tabs.remove(i);
        if (t == current) {
            pageArea.removeView(t.web);
            current = null;
            if (tabs.isEmpty()) newTab(null);
            else select(tabs.get(Math.max(0, i - 1)));
        }
        t.destroy();
        updateChrome();
    }

    private void showTabs() {
        List<String> items = new ArrayList<>();
        for (Tab t : tabs) items.add((t == current ? "▸ " : "   ") + ellipsize(t.title(), 60));
        items.add("+  New tab");
        items.add("✕  Close this tab");
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Tabs")
                .setItems(items.toArray(new String[0]), (d, w) -> {
                    if (w < tabs.size()) select(tabs.get(w));
                    else if (w == tabs.size()) newTab(null);
                    else closeTab(current);
                })
                .show();
    }

    private void showShields() {
        String host = current.host();
        if (host == null) {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Shields")
                    .setMessage(prefs.totalBlocked() + " ads, trackers and threats blocked so far.\n"
                            + Blocker.get(this).ruleCount() + " filter rules active.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        boolean on = current.shieldsOn();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Shields for " + Blocker.site(host))
                .setMessage((on ? "On. " + current.blockedCount() + " blocked on this page."
                        : "Off for this site. Ads and trackers are allowed here.")
                        + "\n\nTurn Shields off only if a site you trust doesn't work.")
                .setPositiveButton(on ? "Turn off for this site" : "Turn back on", (d, w) -> {
                    prefs.toggleShields(host);
                    current.web.reload();
                    updateChrome();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    // ---------- Tab.Host ----------

    @Override
    public void onTabChanged(Tab tab) {
        if (tab != current) return;
        updateChrome();
    }

    private void updateChrome() {
        if (current == null) return;
        if (!address.hasFocus()) address.setText(current.url());
        progress.setProgress(current.web.getProgress());
        progress.setVisibility(current.web.getProgress() < 100 && !current.isHome() ? View.VISIBLE : View.INVISIBLE);
        boolean on = current.shieldsOn();
        shield.setText(on ? "Shields · " + current.blockedCount() : "Shields off");
        tabCount.setText(String.valueOf(tabs.size()));
        remote.pushState();
    }

    @Override
    public WebView onNewTabRequested(Tab opener) {
        Tab t = new Tab(this, prefs, this);
        tabs.add(t);
        select(t);
        return t.web;
    }

    @Override
    public void onRedirectBlocked(Tab tab, String url, String reason) {
        runOnUiThread(() -> {
            noticeUrl = url.startsWith("http") ? url : null;
            noticeText.setText(reason + "\n" + ellipsize(url, 90));
            noticeGo.setVisibility(noticeUrl != null && !Blocker.get(this).isMalicious(Uri.parse(url).getHost() + "")
                    ? View.VISIBLE : View.GONE);
            notice.setVisibility(View.VISIBLE);
            browsing = false;
            notice.getChildAt(notice.getChildCount() - 1).requestFocus();
            remote.pushState();
        });
    }

    @Override
    public void onCloseRequested(Tab tab) {
        closeTab(tab);
    }

    private void hideNotice() {
        if (notice.getVisibility() != View.VISIBLE) return;
        notice.setVisibility(View.GONE);
        enterBrowsing();
        remote.pushState();
    }

    // ---------- TV remote ----------
    // No on-screen cursor: the D-pad moves between links and buttons (WebView's own spatial navigation) and
    // scrolls. For a real pointer, use the Synced app's touchpad, which works in Verse like in any app.

    private void enterBrowsing() {
        browsing = true;
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(address.getWindowToken(), 0);
        if (current != null) current.web.requestFocus();
    }

    private void enterToolbar() {
        browsing = false;
        address.requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (down && current != null) current.userAction();
        if (fullView != null) {
            if (code == KeyEvent.KEYCODE_BACK) {
                if (!down) exitFullscreen();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
        boolean inToolbar = toolbar.findFocus() != null;
        if (notice.getVisibility() == View.VISIBLE && down && code == KeyEvent.KEYCODE_BACK) {
            hideNotice();
            return true;
        }
        if (inToolbar) {
            if (down && (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_BACK) && !editing) {
                enterBrowsing();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
        switch (code) {
            case KeyEvent.KEYCODE_BACK:
                if (!down) back();
                return true;
            case KeyEvent.KEYCODE_MENU:
                if (!down) enterToolbar();
                return true;
            case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                if (down) scrollPage(pageArea.getHeight() * 0.8f);
                return true;
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                if (down) scrollPage(-pageArea.getHeight() * 0.8f);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP: {
                // Up at the very top of a page (nothing left to move to) goes to the toolbar.
                boolean handled = super.dispatchKeyEvent(e);
                if (down && !handled && !current.web.canScrollVertically(-1)) enterToolbar();
                return true;
            }
            default:
                return super.dispatchKeyEvent(e);
        }
    }

    // ---------- fullscreen video ----------

    @Override
    public void onFullscreen(View view, WebChromeClient.CustomViewCallback callback) {
        if (fullView != null) {
            callback.onCustomViewHidden();
            return;
        }
        fullView = view;
        fullCallback = callback;
        view.setBackgroundColor(0xFF000000);
        root.addView(view, new FrameLayout.LayoutParams(MATCH, MATCH));
        root.getChildAt(0).setVisibility(View.INVISIBLE);
        hideSystemBars(true);
        view.setFocusable(true);
        view.requestFocus();
    }

    @Override
    public void onExitFullscreen() {
        if (fullView == null) return;
        root.removeView(fullView);
        fullView = null;
        fullCallback = null;
        root.getChildAt(0).setVisibility(View.VISIBLE);
        hideSystemBars(false);
        if (current != null) current.web.requestFocus();
    }

    /** Back pressed in fullscreen: tell the page, then tear down (the page may not call onHideCustomView). */
    private void exitFullscreen() {
        WebChromeClient.CustomViewCallback cb = fullCallback;
        onExitFullscreen();
        if (cb != null) cb.onCustomViewHidden();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBars(boolean on) {
        getWindow().getDecorView().setSystemUiVisibility(on
                ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                : 0);
    }

    private void back() {
        if (current.web.canGoBack()) current.web.goBack();
        else if (!current.isHome()) current.showHome();
        else if (tabs.size() > 1) closeTab(current);
        else moveTaskToBack(true);
    }

    private void scrollPage(float pixels) {
        current.web.scrollBy(0, Math.round(pixels));
    }

    private static String ellipsize(String s, int max) {
        if (TextUtils.isEmpty(s)) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    // ---------- RemoteServer.Commands: Synced on your phone (called on the UI thread) ----------

    @Override
    public void go(String input) {
        String target = prefs.toUrl(input);
        if (target != null) {
            hideNotice();
            current.load(target);
            enterBrowsing();
        }
    }

    @Override
    public void navigate(String action) {
        current.userAction();
        switch (action) {
            case "back": back(); break;
            case "forward": if (current.web.canGoForward()) current.web.goForward(); break;
            case "reload": current.web.reload(); break;
            case "home": current.showHome(); break;
            case "newtab": newTab(null); break;
            case "closetab": closeTab(current); break;
            case "shields":
                if (current.host() != null) {
                    prefs.toggleShields(current.host());
                    current.web.reload();
                    updateChrome();
                }
                break;
            case "notice-go":
                if (notice.getVisibility() == View.VISIBLE && noticeGo.getVisibility() == View.VISIBLE) noticeGo.performClick();
                break;
            case "notice-stay": hideNotice(); break;
            case "top": current.web.pageUp(true); break;
            case "bottom": current.web.pageDown(true); break;
            default: break;
        }
    }

    @Override
    public void selectTab(int index) {
        if (index >= 0 && index < tabs.size()) select(tabs.get(index));
    }

    @Override
    public void closeTabAt(int index) {
        if (index >= 0 && index < tabs.size()) closeTab(tabs.get(index));
    }

    @Override
    public void scroll(float pixels) {
        scrollPage(pixels);
    }

    @Override
    public void type(String text) {
        current.web.evaluateJavascript(Scripts.typeText(text), null);
    }

    @Override
    public void key(int keyCode) {
        current.userAction();
        current.web.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        current.web.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
    }
    @Override
    public String state() {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            org.json.JSONArray list = new org.json.JSONArray();
            for (Tab t : tabs) {
                org.json.JSONObject j = new org.json.JSONObject();
                j.put("title", t.title());
                j.put("url", t.url());
                j.put("active", t == current);
                list.put(j);
            }
            o.put("t", "state");
            o.put("tabs", list);
            o.put("url", current == null ? "" : current.url());
            o.put("title", current == null ? "" : current.title());
            o.put("blocked", current == null ? 0 : current.blockedCount());
            o.put("shields", current == null || current.shieldsOn());
            o.put("canBack", current != null && current.web.canGoBack());
            o.put("progress", current == null ? 100 : current.web.getProgress());
            boolean showingNotice = notice.getVisibility() == View.VISIBLE;
            o.put("notice", showingNotice ? noticeText.getText().toString() : "");
            o.put("noticeCanGo", showingNotice && noticeGo.getVisibility() == View.VISIBLE);
        } catch (org.json.JSONException ignored) {
        }
        return o.toString();
    }
}
