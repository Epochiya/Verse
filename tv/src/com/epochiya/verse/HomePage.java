package com.epochiya.verse;

import android.text.TextUtils;

import java.text.NumberFormat;
import java.util.Locale;

/** The new-tab page: private search, speed dial, and how much Verse has blocked. No network requests. */
final class HomePage {
    private HomePage() {
    }

    static String html(Prefs prefs, Blocker blocker) {
        String accent = String.format("#%06X", prefs.accent() & 0xFFFFFF);
        String engine = Prefs.SEARCH_NAMES[prefs.get(Prefs.SEARCH) % Prefs.SEARCH_NAMES.length];
        String action = Prefs.SEARCH_URLS[prefs.get(Prefs.SEARCH) % Prefs.SEARCH_URLS.length];
        String base = action.substring(0, action.indexOf('?'));
        StringBuilder hidden = new StringBuilder();
        for (String pair : action.substring(action.indexOf('?') + 1).split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv[0].equals("q")) continue;
            hidden.append("<input type=hidden name=\"").append(esc(kv[0])).append("\" value=\"")
                    .append(esc(kv.length > 1 ? kv[1] : "")).append("\">");
        }
        StringBuilder tiles = new StringBuilder();
        for (String[] d : prefs.dial()) {
            String letter = d[0].isEmpty() ? "?" : d[0].substring(0, 1).toUpperCase(Locale.ROOT);
            tiles.append("<a class=tile href=\"").append(esc(d[1])).append("\"><span class=ico>")
                    .append(esc(letter)).append("</span><span class=lbl>").append(esc(d[0])).append("</span></a>");
        }
        String blocked = NumberFormat.getIntegerInstance().format(prefs.totalBlocked());
        String rules = blocker.ruleCount() > 0
                ? NumberFormat.getIntegerInstance().format(blocker.ruleCount()) + " filter rules active"
                : "Downloading filter lists…";
        return "<!doctype html><html><head><meta charset=utf-8>"
                + "<meta name=viewport content=\"width=device-width,initial-scale=1\"><title>New tab</title><style>"
                + ":root{--a:" + accent + "}*{box-sizing:border-box}"
                + "body{margin:0;min-height:100vh;font-family:system-ui,sans-serif;color:#E8E6F0;"
                + "background:radial-gradient(ellipse at 20% 0%,color-mix(in srgb,var(--a) 28%,#0F0F14),#0F0F14 60%);"
                + "display:flex;flex-direction:column;align-items:center;padding:7vh 6vw}"
                + "h1{font-weight:300;font-size:56px;margin:0 0 4px;letter-spacing:-1px}h1 b{color:var(--a);font-weight:600}"
                + ".sub{color:#9A97A8;margin-bottom:32px;font-size:17px}"
                + "form{width:min(760px,100%);display:flex;background:#1C1B24;border:2px solid #2C2A38;border-radius:32px;"
                + "padding:6px 6px 6px 26px}form:focus-within{border-color:var(--a)}"
                + "input{flex:1;background:none;border:0;color:#fff;font-size:22px;outline:none}"
                + "button{background:var(--a);color:#0F0F14;border:0;border-radius:26px;font-size:18px;font-weight:600;padding:12px 26px}"
                + ".grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(150px,1fr));gap:18px;width:min(900px,100%);margin-top:44px}"
                + ".tile{display:flex;flex-direction:column;align-items:center;gap:10px;text-decoration:none;color:#E8E6F0;"
                + "padding:18px 8px;border-radius:20px;background:#1C1B24;border:2px solid transparent}"
                + ".tile:hover,.tile:focus{border-color:var(--a);outline:none;transform:scale(1.04)}"
                + ".ico{width:56px;height:56px;border-radius:16px;display:grid;place-items:center;font-size:26px;font-weight:700;"
                + "background:color-mix(in srgb,var(--a) 22%,#24232E);color:var(--a)}.lbl{font-size:16px}"
                + ".stats{margin-top:auto;padding-top:40px;color:#9A97A8;font-size:15px;text-align:center}"
                + ".stats b{color:var(--a);font-size:20px}"
                + "</style></head><body>"
                + "<h1><b>Verse</b></h1><div class=sub>Private by default. Search with " + esc(engine) + ".</div>"
                + "<form action=\"" + esc(base) + "\" method=get>" + hidden
                + "<input name=q placeholder=\"Search or type a web address\" autocomplete=off>"
                + "<button>Search</button></form>"
                + "<div class=grid>" + tiles + "</div>"
                + "<div class=stats><b>" + blocked + "</b> ads, trackers and threats blocked<br>" + esc(rules) + "</div>"
                + "</body></html>";
    }

    static String esc(String s) {
        return TextUtils.htmlEncode(s);
    }
}
