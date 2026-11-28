package com.epochiya.verse;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Network and cosmetic filtering from public filter lists (EasyList, EasyPrivacy, uBlock Origin's lists,
 * Peter Lowe's, URLhaus, phishing hosts, EasyList Cookie). Lists are downloaded on the TV, cached, and
 * refreshed every few days. Matching uses host sets plus token-indexed URL rules, like uBlock Origin does.
 */
final class Blocker {
    enum Kind { ABP, HOSTS, MALWARE_ABP, MALWARE_HOSTS }

    static final class FilterList {
        final String name, url;
        final Kind kind;

        FilterList(String name, String url, Kind kind) {
            this.name = name;
            this.url = url;
            this.kind = kind;
        }
    }

    static final FilterList[] LISTS = {
            new FilterList("easylist", "https://easylist.to/easylist/easylist.txt", Kind.ABP),
            new FilterList("easyprivacy", "https://easylist.to/easylist/easyprivacy.txt", Kind.ABP),
            new FilterList("ubo-filters", "https://ublockorigin.github.io/uAssets/filters/filters.txt", Kind.ABP),
            new FilterList("ubo-privacy", "https://ublockorigin.github.io/uAssets/filters/privacy.txt", Kind.ABP),
            new FilterList("ubo-quickfixes", "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", Kind.ABP),
            new FilterList("ubo-badware", "https://ublockorigin.github.io/uAssets/filters/badware.txt", Kind.MALWARE_ABP),
            new FilterList("peterlowe", "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext", Kind.HOSTS),
            new FilterList("urlhaus", "https://urlhaus.abuse.ch/downloads/hostfile/", Kind.MALWARE_HOSTS),
            new FilterList("phishing", "https://malware-filter.gitlab.io/malware-filter/phishing-filter-hosts.txt", Kind.MALWARE_HOSTS),
            new FilterList("cookies", "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt", Kind.ABP),
    };

    // Request types, as in uBlock Origin / Adblock Plus filter options.
    static final int SCRIPT = 1, IMAGE = 2, STYLESHEET = 4, SUBDOCUMENT = 8, XHR = 16, MEDIA = 32, FONT = 64,
            OTHER = 128, WEBSOCKET = 256, PING = 512, OBJECT = 1024, ALL_TYPES = 2047;

    private static int typeBit(String option) {
        switch (option) {
            case "script": return SCRIPT;
            case "image": return IMAGE;
            case "stylesheet": case "css": return STYLESHEET;
            case "subdocument": case "frame": return SUBDOCUMENT;
            case "xmlhttprequest": case "xhr": return XHR;
            case "media": return MEDIA;
            case "font": return FONT;
            case "other": return OTHER;
            case "websocket": return WEBSOCKET;
            case "ping": case "beacon": return PING;
            case "object": case "object-subrequest": return OBJECT;
            default: return 0;
        }
    }

    /** WebView doesn't say what a request is for, so infer it from the Accept header and the file extension. */
    static int requestType(String url, String accept) {
        String a = accept == null ? "" : accept.toLowerCase(Locale.ROOT);
        if (a.startsWith("text/css")) return STYLESHEET;
        if (a.startsWith("image/")) return IMAGE;
        if (a.startsWith("text/html")) return SUBDOCUMENT;
        String path = url.toLowerCase(Locale.ROOT);
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        if (path.endsWith(".js") || path.endsWith(".mjs")) return SCRIPT;
        if (path.endsWith(".css")) return STYLESHEET;
        if (path.matches(".*\\.(png|jpe?g|gif|webp|avif|svg|ico|bmp)$")) return IMAGE;
        if (path.matches(".*\\.(woff2?|ttf|otf|eot)$")) return FONT;
        if (path.matches(".*\\.(mp4|webm|m3u8|mpd|ts|mp3|m4a|aac|ogg)$")) return MEDIA;
        return SCRIPT | XHR | OTHER | PING | OBJECT; // unknown: could be any of these
    }

    private static final long MAX_AGE_MS = 4L * 24 * 3600 * 1000;
    private static final int GENERIC_CSS_CAP = 4000;
    private static final Set<String> SKIP_OPTIONS = new HashSet<>(java.util.Arrays.asList(
            "csp", "redirect", "redirect-rule", "removeparam", "header", "permissions", "replace", "urltransform",
            "uritransform", "badfilter", "generichide", "elemhide", "specifichide", "ghide", "ehide", "shide",
            "1p", "first-party", "~third-party", "~3p", "denyallow", "method", "to", "strict1p", "strict3p",
            "inline-script", "inline-font", "cname", "ipaddress", "responseheader", "jsonprune"));

    private static Blocker instance;

    static synchronized Blocker get(Context c) {
        if (instance == null) instance = new Blocker(c.getApplicationContext());
        return instance;
    }

    private final File dir;
    private final CountDownLatch ready = new CountDownLatch(1);
    private volatile Data data = new Data();
    private volatile boolean updating;

    private Blocker(Context c) {
        dir = new File(c.getFilesDir(), "lists");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        Thread t = new Thread(() -> {
            reload();
            ready.countDown();
            if (needsUpdate()) update(false);
        }, "blocker-load");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        t.start();
    }

    // ---------- public API ----------

    /** Wait a little for lists on first use so the first page isn't unfiltered. */
    void awaitReady() {
        try {
            ready.await(4, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
    }

    int ruleCount() {
        return data.rules;
    }

    long lastUpdated() {
        long newest = 0;
        for (FilterList l : LISTS) newest = Math.max(newest, new File(dir, l.name + ".txt").lastModified());
        return newest;
    }

    boolean isUpdating() {
        return updating;
    }

    /** True when a request should be blocked. pageHost may be null for top-level navigations. */
    boolean shouldBlock(String url, String host, String pageHost, int requestType) {
        Data d = data;
        host = host.toLowerCase(Locale.ROOT);
        for (String h = host; h != null; h = parent(h)) {
            if (d.allowHosts.contains(h)) return false;
        }
        boolean thirdParty = pageHost != null && !site(host).equals(site(pageHost));
        for (String h = host; h != null; h = parent(h)) {
            if (d.blockHosts.contains(h) || d.maliciousHosts.contains(h)) return true;
            if (thirdParty && d.thirdPartyHosts.contains(h)) return true;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        for (Rule r : d.untokened) if (r.matches(lower, host, pageHost, thirdParty, requestType)) return true;
        int i = 0, n = lower.length();
        Set<String> seen = new HashSet<>();
        while (i < n) {
            while (i < n && !tokenChar(lower.charAt(i))) i++;
            int start = i;
            while (i < n && tokenChar(lower.charAt(i))) i++;
            if (i - start < 3) continue;
            String token = lower.substring(start, i);
            if (!seen.add(token)) continue;
            List<Rule> rules = d.tokenRules.get(token);
            if (rules == null) continue;
            for (Rule r : rules) if (r.matches(lower, host, pageHost, thirdParty, requestType)) return true;
        }
        return false;
    }

    /** Pop-up / redirect destinations the lists say should never be opened (includes malware sites). */
    boolean isBadDestination(String host) {
        Data d = data;
        for (String h = host.toLowerCase(Locale.ROOT); h != null; h = parent(h)) {
            if (d.maliciousHosts.contains(h) || d.navigationHosts.contains(h) || d.blockHosts.contains(h)) return true;
        }
        return false;
    }

    /** Known malware / phishing / scam host (used for the full-page warning and the redirect shield). */
    boolean isMalicious(String host) {
        Data d = data;
        for (String h = host.toLowerCase(Locale.ROOT); h != null; h = parent(h)) {
            if (d.maliciousHosts.contains(h)) return true;
        }
        return false;
    }

    /** CSS that hides ad slots, cookie banners and similar on this site. */
    String cosmeticCss(String host, boolean generic) {
        Data d = data;
        StringBuilder css = new StringBuilder();
        Set<String> exceptions = new HashSet<>();
        for (String h = host; h != null; h = parent(h)) {
            Set<String> ex = d.cssExceptions.get(h);
            if (ex != null) exceptions.addAll(ex);
        }
        List<String> selectors = new ArrayList<>();
        for (String h = host; h != null; h = parent(h)) {
            List<String> s = d.siteCss.get(h);
            if (s != null) for (String sel : s) if (!exceptions.contains(sel)) selectors.add(sel);
        }
        if (generic) for (String sel : d.genericCss) if (!exceptions.contains(sel)) selectors.add(sel);
        for (int i = 0; i < selectors.size(); i += 400) {
            List<String> chunk = selectors.subList(i, Math.min(selectors.size(), i + 400));
            css.append(android.text.TextUtils.join(",", chunk)).append("{display:none!important}\n");
        }
        return css.toString();
    }

    /** Downloads every list, then swaps in the new rules. */
    void update(boolean force) {
        if (updating) return;
        updating = true;
        try {
            boolean changed = false;
            for (FilterList l : LISTS) {
                File f = new File(dir, l.name + ".txt");
                if (!force && f.exists() && System.currentTimeMillis() - f.lastModified() < MAX_AGE_MS) continue;
                changed |= download(l.url, f);
            }
            if (changed) reload();
        } finally {
            updating = false;
        }
    }

    // ---------- loading ----------

    private boolean needsUpdate() {
        for (FilterList l : LISTS) {
            File f = new File(dir, l.name + ".txt");
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > MAX_AGE_MS) return true;
        }
        return false;
    }

    private static boolean download(String url, File target) {
        File tmp = new File(target.getPath() + ".part");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "Verse");
            if (c.getResponseCode() != 200) return false;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                byte[] b = new byte[32768];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            return tmp.length() > 0 && tmp.renameTo(target);
        } catch (IOException e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private void reload() {
        Data d = new Data();
        for (FilterList l : LISTS) {
            File f = new File(dir, l.name + ".txt");
            if (!f.exists()) continue;
            try (BufferedReader r = new BufferedReader(new FileReader(f), 65536)) {
                String line;
                while ((line = r.readLine()) != null) {
                    switch (l.kind) {
                        case HOSTS: hostsLine(d, line, false); break;
                        case MALWARE_HOSTS: hostsLine(d, line, true); break;
                        case MALWARE_ABP: abpLine(d, line, true); break;
                        default: abpLine(d, line, false);
                    }
                }
            } catch (IOException ignored) {
            }
        }
        data = d;
    }

    private static void hostsLine(Data d, String line, boolean malicious) {
        line = line.trim();
        if (line.isEmpty() || line.charAt(0) == '#') return;
        String[] parts = line.split("\\s+");
        String host = parts.length >= 2 ? parts[1] : parts[0];
        host = host.toLowerCase(Locale.ROOT);
        if (host.equals("localhost") || host.indexOf('.') < 0) return;
        (malicious ? d.maliciousHosts : d.blockHosts).add(host);
        d.rules++;
    }

    private static void abpLine(Data d, String line, boolean malicious) {
        line = line.trim();
        if (line.isEmpty() || line.charAt(0) == '!' || line.charAt(0) == '[') return;

        int cos = line.indexOf('#');
        if (cos >= 0 && cos + 1 < line.length()) {
            char next = line.charAt(cos + 1);
            if (next == '#' || next == '@' || next == '?' || next == '$' || next == '%') {
                cosmetic(d, line, cos);
                return;
            }
        }

        boolean exception = line.startsWith("@@");
        if (exception) line = line.substring(2);
        if (line.length() > 1 && line.charAt(0) == '/' && line.endsWith("/")) return; // regex rules

        String pattern = line;
        boolean thirdParty = false;
        boolean navigationOnly = false;
        int types = 0, notTypes = 0;
        String[] include = null, exclude = null;
        int dollar = line.lastIndexOf('$');
        if (dollar >= 0 && dollar < line.length() - 1 && line.indexOf('/', dollar) < 0) {
            pattern = line.substring(0, dollar);
            for (String opt : line.substring(dollar + 1).toLowerCase(Locale.ROOT).split(",")) {
                String key = opt.contains("=") ? opt.substring(0, opt.indexOf('=')) : opt;
                if (SKIP_OPTIONS.contains(key)) return;
                boolean negated = key.startsWith("~");
                int type = typeBit(negated ? key.substring(1) : key);
                if (key.equals("third-party") || key.equals("3p")) thirdParty = true;
                else if (key.equals("domain") || key.equals("from")) {
                    List<String> in = new ArrayList<>(), out = new ArrayList<>();
                    for (String dom : opt.substring(opt.indexOf('=') + 1).split("\\|")) {
                        if (dom.startsWith("~")) out.add(dom.substring(1));
                        else if (!dom.isEmpty()) in.add(dom);
                    }
                    include = in.isEmpty() ? null : in.toArray(new String[0]);
                    exclude = out.isEmpty() ? null : out.toArray(new String[0]);
                } else if (key.equals("popup") || key.equals("document") || key.equals("doc")) {
                    navigationOnly = true;
                } else if (type != 0) {
                    if (negated) notTypes |= type;
                    else types |= type;
                } else if (!key.equals("important") && !key.equals("match-case") && !key.equals("all")) {
                    return; // an option we don't understand: skip rather than over-block
                }
            }
            if (navigationOnly && types == 0 && notTypes == 0) {
                // "Never open this site" (pop-ups / whole-page navigations). Used by the redirect shield only,
                // never for a page's own images, styles or scripts.
                String host = anchoredHost(pattern);
                if (host != null && !exception) {
                    d.navigationHosts.add(host);
                    d.rules++;
                }
                return;
            }
        }
        if (types == 0) types = ALL_TYPES;
        types &= ~notTypes;
        if (types == 0) return;
        pattern = pattern.toLowerCase(Locale.ROOT);
        if (pattern.isEmpty() || pattern.equals("*")) return;

        if (exception) {
            String host = anchoredHost(pattern);
            if (host != null && include == null) d.allowHosts.add(host);
            return;
        }

        String host = null;
        String rest = pattern;
        if (pattern.startsWith("||")) {
            String p = pattern.substring(2);
            int i = 0;
            while (i < p.length() && hostChar(p.charAt(i))) i++;
            host = p.substring(0, i);
            rest = p.substring(i);
            if (host.isEmpty() || host.indexOf('.') < 0 && rest.isEmpty()) return;
            if ((rest.isEmpty() || rest.equals("^") || rest.equals("^|")) && include == null && exclude == null
                    && types == ALL_TYPES) {
                if (malicious) d.maliciousHosts.add(host);
                else if (thirdParty) d.thirdPartyHosts.add(host);
                else d.blockHosts.add(host);
                d.rules++;
                return;
            }
        } else if (pattern.startsWith("|")) {
            rest = pattern.substring(1);
        }
        if (rest.endsWith("|")) rest = rest.substring(0, rest.length() - 1);
        if (rest.endsWith("^")) rest = rest.substring(0, rest.length() - 1);
        rest = rest.replace('^', '*');
        String[] parts = rest.isEmpty() ? new String[0] : rest.split("\\*+", -1);
        List<String> kept = new ArrayList<>();
        for (String s : parts) if (!s.isEmpty()) kept.add(s);
        Rule rule = new Rule(host, kept.toArray(new String[0]), thirdParty, include, exclude,
                host != null && !rest.startsWith("*"), types);
        String token = rule.token();
        if (token == null && host != null) token = longestToken(host);
        if (token == null) {
            if (d.untokened.size() < 300) d.untokened.add(rule);
            else return;
        } else {
            List<Rule> list = d.tokenRules.get(token);
            if (list == null) d.tokenRules.put(token, list = new ArrayList<>(2));
            list.add(rule);
        }
        d.rules++;
    }

    private static void cosmetic(Data d, String line, int at) {
        boolean exception = line.startsWith("#@#", at);
        boolean plain = line.startsWith("##", at);
        if (!plain && !exception) return; // procedural/scriptlet filters are not supported
        String selector = line.substring(at + (exception ? 3 : 2)).trim();
        if (selector.isEmpty() || selector.startsWith("+js") || selector.startsWith("^") || selector.contains(":-abp-")
                || selector.contains(":has-text(") || selector.contains(":style(") || selector.contains(":xpath(")
                || selector.contains(":upward(") || selector.contains(":remove") || selector.contains(":matches-")
                || selector.contains(":min-text-length") || selector.contains(":watch-attr") || selector.contains(":others(")
                || selector.contains("{")) {
            return;
        }
        String domains = line.substring(0, at);
        if (domains.isEmpty()) {
            if (!exception && d.genericCss.size() < GENERIC_CSS_CAP) d.genericCss.add(selector);
            return;
        }
        for (String dom : domains.toLowerCase(Locale.ROOT).split(",")) {
            dom = dom.trim();
            if (dom.isEmpty() || dom.startsWith("~") || dom.endsWith(".*")) continue;
            if (exception) {
                Set<String> s = d.cssExceptions.get(dom);
                if (s == null) d.cssExceptions.put(dom, s = new HashSet<>());
                s.add(selector);
            } else {
                List<String> s = d.siteCss.get(dom);
                if (s == null) d.siteCss.put(dom, s = new ArrayList<>(2));
                s.add(selector);
            }
        }
    }

    // ---------- helpers ----------

    private static String anchoredHost(String pattern) {
        if (!pattern.startsWith("||")) return null;
        String p = pattern.substring(2).toLowerCase(Locale.ROOT);
        int i = 0;
        while (i < p.length() && hostChar(p.charAt(i))) i++;
        String rest = p.substring(i);
        if (i == 0 || !(rest.isEmpty() || rest.equals("^") || rest.equals("^|"))) return null;
        return p.substring(0, i);
    }

    static String parent(String host) {
        int dot = host.indexOf('.');
        if (dot < 0) return null;
        String p = host.substring(dot + 1);
        return p.indexOf('.') < 0 ? null : p;
    }

    /** Rough registrable domain ("site"), good enough to tell first- from third-party. */
    static String site(String host) {
        String[] l = host.split("\\.");
        if (l.length <= 2) return host;
        String sld = l[l.length - 2];
        boolean cc = l[l.length - 1].length() == 2 && (sld.equals("co") || sld.equals("com") || sld.equals("net")
                || sld.equals("org") || sld.equals("gov") || sld.equals("ac") || sld.equals("edu") || sld.equals("ne"));
        int keep = cc ? 3 : 2;
        StringBuilder sb = new StringBuilder();
        for (int i = l.length - keep; i < l.length; i++) {
            if (sb.length() > 0) sb.append('.');
            sb.append(l[i]);
        }
        return sb.toString();
    }

    private static boolean hostChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_';
    }

    static boolean tokenChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '%';
    }

    private static String longestToken(String s) {
        String best = null;
        int i = 0, n = s.length();
        while (i < n) {
            while (i < n && !tokenChar(s.charAt(i))) i++;
            int start = i;
            while (i < n && tokenChar(s.charAt(i))) i++;
            if (i - start >= 3 && (best == null || i - start > best.length())) best = s.substring(start, i);
        }
        return best;
    }

    private static final class Rule {
        final String host;
        final String[] parts;
        final boolean thirdParty, anchoredAfterHost;
        final String[] include, exclude;

        final int types;

        Rule(String host, String[] parts, boolean thirdParty, String[] include, String[] exclude, boolean anchoredAfterHost, int types) {
            this.types = types;
            this.host = host;
            this.parts = parts;
            this.thirdParty = thirdParty;
            this.include = include;
            this.exclude = exclude;
            this.anchoredAfterHost = anchoredAfterHost;
        }

        /** A token fully enclosed by separators inside one part, so it is also a whole token in matching URLs. */
        String token() {
            String best = null;
            for (String p : parts) {
                int i = 0, n = p.length();
                while (i < n) {
                    while (i < n && !tokenChar(p.charAt(i))) i++;
                    int start = i;
                    while (i < n && tokenChar(p.charAt(i))) i++;
                    boolean closedLeft = start > 0, closedRight = i < n;
                    if (i - start >= 3 && closedLeft && closedRight && (best == null || i - start > best.length())) {
                        best = p.substring(start, i);
                    }
                }
            }
            return best;
        }

        boolean matches(String url, String reqHost, String pageHost, boolean isThirdParty, int requestType) {
            if ((types & requestType) == 0) return false;
            if (thirdParty && !isThirdParty) return false;
            if (include != null || exclude != null) {
                if (pageHost == null) return false;
                if (include != null && !anyDomain(pageHost, include)) return false;
                if (exclude != null && anyDomain(pageHost, exclude)) return false;
            }
            int pos = 0;
            if (host != null) {
                if (!(reqHost.equals(host) || reqHost.endsWith("." + host))) return false;
                int at = url.indexOf(host, url.indexOf("://") + 3);
                if (at < 0) return false;
                pos = at + host.length();
                int slash = url.indexOf('/', pos);
                if (slash < 0) slash = url.length();
                if (anchoredAfterHost && parts.length > 0) {
                    if (!url.startsWith(parts[0], pos) && !url.startsWith(parts[0], slash)) return false;
                    pos = (url.startsWith(parts[0], pos) ? pos : slash) + parts[0].length();
                    return rest(url, pos, 1);
                }
            }
            return rest(url, pos, 0);
        }

        private boolean rest(String url, int pos, int from) {
            for (int i = from; i < parts.length; i++) {
                int at = url.indexOf(parts[i], pos);
                if (at < 0) return false;
                pos = at + parts[i].length();
            }
            return true;
        }

        @Override
        public String toString() {
            return (host == null ? "" : "||" + host) + (anchoredAfterHost ? "" : "*") + java.util.Arrays.toString(parts);
        }

        private static boolean anyDomain(String host, String[] domains) {
            for (String d : domains) if (host.equals(d) || host.endsWith("." + d)) return true;
            return false;
        }
    }

    private static final class Data {
        final Set<String> blockHosts = new HashSet<>(200_000);
        final Set<String> thirdPartyHosts = new HashSet<>();
        final Set<String> allowHosts = new HashSet<>();
        final Set<String> maliciousHosts = new HashSet<>(50_000);
        final Set<String> navigationHosts = new HashSet<>();
        final Map<String, List<Rule>> tokenRules = new HashMap<>(40_000);
        final List<Rule> untokened = new ArrayList<>();
        final List<String> genericCss = new ArrayList<>();
        final Map<String, List<String>> siteCss = new HashMap<>();
        final Map<String, Set<String>> cssExceptions = new HashMap<>();
        int rules;
    }

    static List<FilterList> lists() {
        return Collections.unmodifiableList(java.util.Arrays.asList(LISTS));
    }
}
