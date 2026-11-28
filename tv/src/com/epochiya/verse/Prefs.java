package com.epochiya.verse;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Every user choice. Defaults are the most private settings that still let sites work. */
final class Prefs {
    static final String ACCENT = "accent";
    static final String SEARCH = "search";
    static final String COOKIES = "cookies";
    static final String CLEAR_ON_EXIT = "clearOnExit";
    static final String JAVASCRIPT = "javascript";
    static final String SITE_MODE = "siteMode";
    static final String TEXT_SIZE = "textSize";
    static final String REDIRECT_SHIELD = "redirectShield";
    static final String COSMETIC = "cosmetic";
    static final String CURSOR_SPEED = "cursorSpeed";

    static final int[] ACCENT_COLORS = {0xFFFB923C, 0xFF2DD4BF, 0xFF60A5FA, 0xFFA78BFA, 0xFFFB7185, 0xFFA3E635};
    static final String[] ACCENT_NAMES = {"Ember", "Teal", "Blue", "Violet", "Rose", "Lime"};
    static final String[] SEARCH_NAMES = {"DuckDuckGo", "Brave Search", "Startpage", "Mojeek", "Google"};
    static final String[] SEARCH_URLS = {
            "https://duckduckgo.com/?kp=-2&k1=-1&q=",
            "https://search.brave.com/search?q=",
            "https://www.startpage.com/do/search?q=",
            "https://www.mojeek.com/search?q=",
            "https://www.google.com/search?q="};
    static final String[] COOKIE_NAMES = {"Block third-party", "Block all", "Allow all"};
    static final String[] SITE_MODE_NAMES = {"Desktop", "Mobile"};
    static final String[] TEXT_SIZE_NAMES = {"100%", "125%", "150%", "175%"};
    static final int[] TEXT_SIZES = {100, 125, 150, 175};
    static final String[] COSMETIC_NAMES = {"Strict (hide everywhere)", "Site rules only"};
    static final String[] CURSOR_SPEED_NAMES = {"Slow", "Normal", "Fast"};
    static final String[] ON_OFF = {"Off", "On"};

    static final String[][] DEFAULT_DIAL = {
            {"YouTube", "https://www.youtube.com"},
            {"Wikipedia", "https://www.wikipedia.org"},
            {"DuckDuckGo", "https://duckduckgo.com"},
            {"Reddit", "https://www.reddit.com"},
            {"News", "https://news.ycombinator.com"},
            {"Maps", "https://www.openstreetmap.org"},
    };

    private final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences("verse", Context.MODE_PRIVATE);
    }

    int rev() {
        return sp.getInt("rev", 0);
    }

    int get(String key) {
        switch (key) {
            case CLEAR_ON_EXIT:
            case JAVASCRIPT:
            case REDIRECT_SHIELD: return sp.getInt(key, 1);
            case TEXT_SIZE:
            case CURSOR_SPEED: return sp.getInt(key, 1);
            default: return sp.getInt(key, 0);
        }
    }

    boolean on(String key) {
        return get(key) == 1;
    }

    void cycle(String key, int count) {
        sp.edit().putInt(key, (get(key) + 1) % count).putInt("rev", rev() + 1).apply();
    }

    int accent() {
        return ACCENT_COLORS[get(ACCENT) % ACCENT_COLORS.length];
    }

    int textZoom() {
        return TEXT_SIZES[get(TEXT_SIZE) % TEXT_SIZES.length];
    }

    float cursorSpeed() {
        return new float[]{0.7f, 1f, 1.5f}[get(CURSOR_SPEED) % 3];
    }

    /** Turns what was typed in the address bar into a URL: a web address, or a private search. */
    String toUrl(String input) {
        String s = input.trim();
        if (s.isEmpty()) return null;
        if (s.matches("(?i)^(https?)://.*")) return s;
        if (!s.contains(" ") && (s.matches("(?i)^[a-z0-9.-]+\\.[a-z]{2,}(:\\d+)?(/.*)?$") || s.startsWith("localhost"))) {
            return "https://" + s;
        }
        return SEARCH_URLS[get(SEARCH) % SEARCH_URLS.length] + Uri.encode(s);
    }

    // Sites where the user turned Shields off.
    Set<String> shieldsOff() {
        return new HashSet<>(sp.getStringSet("shieldsOff", Collections.<String>emptySet()));
    }

    boolean shieldsOn(String host) {
        return host == null || !shieldsOff().contains(Blocker.site(host));
    }

    void toggleShields(String host) {
        Set<String> off = shieldsOff();
        String site = Blocker.site(host);
        if (!off.remove(site)) off.add(site);
        sp.edit().putStringSet("shieldsOff", off).apply();
    }

    void clearShieldExceptions() {
        sp.edit().remove("shieldsOff").putInt("rev", rev() + 1).apply();
    }

    long totalBlocked() {
        return sp.getLong("totalBlocked", 0);
    }

    void addBlocked(long n) {
        sp.edit().putLong("totalBlocked", totalBlocked() + n).apply();
    }

    /** Speed dial: "Title|url" lines. */
    List<String[]> dial() {
        String s = sp.getString("dial", null);
        List<String[]> out = new ArrayList<>();
        if (s == null) {
            out.addAll(Arrays.asList(DEFAULT_DIAL));
            return out;
        }
        for (String line : s.split("\n")) {
            int bar = line.indexOf('|');
            if (bar > 0) out.add(new String[]{line.substring(0, bar), line.substring(bar + 1)});
        }
        return out;
    }

    void setDial(List<String[]> items) {
        List<String> lines = new ArrayList<>();
        for (String[] i : items) lines.add(i[0].replace("|", " ") + "|" + i[1]);
        sp.edit().putString("dial", TextUtils.join("\n", lines)).apply();
    }
}
