package com.epochiya.verse.remote;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import com.epochiya.verse.remote.adb.AdbConnection;
import com.epochiya.verse.remote.adb.AdbKey;
import com.epochiya.verse.remote.adb.AdbStream;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Connects to the TV over ADB, installs/updates Verse if needed, hands Verse a one-time token, and then talks
 * to Verse's control port (127.0.0.1:38300 on the TV) through the ADB connection. Nothing is exposed on the network.
 */
final class VerseLink {
    enum State { DISCONNECTED, CONNECTING, APPROVAL, CONNECTED, FAILED }

    interface Listener {
        void onLinkState(State state, String detail);

        void onBrowserState(JSONObject state);
    }

    private static final String VERSE = "com.epochiya.verse";
    private static final String STAMP = "/data/local/tmp/verse.sha";
    private static final int PORT = 38300;

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newCachedThreadPool();
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private volatile int generation;
    private volatile AdbConnection connection;
    private volatile OutputStream out;
    private volatile State state = State.DISCONNECTED;
    private volatile String host;
    private float carryX, carryY;

    VerseLink(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    State state() {
        return state;
    }

    String host() {
        return host;
    }

    void connect(String target) {
        final int gen = ++generation;
        close();
        host = target;
        set(State.CONNECTING, "");
        io.execute(() -> open(gen, target));
    }

    void disconnect() {
        ++generation;
        close();
        set(State.DISCONNECTED, "");
    }

    private void set(State s, String detail) {
        state = s;
        main.post(() -> listener.onLinkState(s, detail));
    }

    private void close() {
        AdbConnection c = connection;
        connection = null;
        out = null;
        if (c != null) c.close();
    }

    private void open(int gen, String target) {
        AdbConnection c = null;
        try {
            AdbKey key = AdbKey.loadOrCreate(context.getFilesDir());
            c = AdbConnection.connect(target, 5555, key, "Verse Remote on " + Build.MODEL, () -> {
                if (gen == generation) set(State.APPROVAL, "");
            });
            ensureVerse(c);
            byte[] random = new byte[24];
            new SecureRandom().nextBytes(random);
            StringBuilder token = new StringBuilder();
            for (byte b : random) token.append(String.format("%02x", b));
            c.run("am broadcast -n " + VERSE + "/.RemoteAuthReceiver --es token " + token);
            c.run("am start -n " + VERSE + "/.BrowserActivity");
            AdbStream s = null;
            for (int i = 0; i < 20 && s == null; i++) {
                try {
                    s = c.open("tcp:" + PORT);
                } catch (IOException e) {
                    Thread.sleep(250); // Verse still starting
                }
            }
            if (s == null) throw new IOException("Verse didn't start on the TV");
            OutputStream o = s.getOutputStream();
            o.write(("{\"t\":\"auth\",\"token\":\"" + token + "\"}\n").getBytes(StandardCharsets.UTF_8));
            if (gen != generation) throw new IOException("cancelled");
            connection = c;
            out = o;
            set(State.CONNECTED, target);
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = in.readLine()) != null) {
                try {
                    JSONObject state = new JSONObject(line);
                    main.post(() -> listener.onBrowserState(state));
                } catch (JSONException ignored) {
                }
            }
            throw new IOException("Verse closed the connection");
        } catch (IOException | InterruptedException e) {
            if (c != null) c.close();
            if (gen != generation) return;
            connection = null;
            out = null;
            String m = e.getMessage() == null ? "Connection failed" : e.getMessage();
            if (e instanceof java.net.ConnectException) m = "TV refused the connection. Is network debugging on?";
            if (e instanceof java.net.SocketTimeoutException) m = "No answer from the TV. Was the prompt accepted?";
            set(State.FAILED, m);
        }
    }

    /** Installs the bundled Verse when the TV doesn't have this exact build. */
    private void ensureVerse(AdbConnection c) throws IOException {
        byte[] apk = asset("Verse.apk");
        String sha = sha256(apk);
        boolean installed = c.run("pm path " + VERSE).contains("package:");
        String stamp = c.run("cat " + STAMP + " 2>/dev/null").trim();
        if (installed && stamp.equals(sha)) return;
        String tmp = "/data/local/tmp/verse.apk";
        c.push(apk, tmp);
        String result = c.run("pm install -r " + tmp);
        c.run("rm " + tmp);
        if (result.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") || result.contains("INSTALL_FAILED_VERSION_DOWNGRADE")) {
            // A differently signed or newer Verse is already there; keep using it.
            return;
        }
        if (!result.contains("Success")) throw new IOException("The TV wouldn't install Verse");
        c.run("echo " + sha + " > " + STAMP);
    }

    // ---------- commands ----------

    private void send(JSONObject o) {
        OutputStream o2 = out;
        if (o2 == null) return;
        byte[] line = (o.toString() + "\n").getBytes(StandardCharsets.UTF_8);
        writer.execute(() -> {
            try {
                o2.write(line);
            } catch (IOException ignored) {
            }
        });
    }

    private static JSONObject msg(String type) {
        JSONObject o = new JSONObject();
        try {
            o.put("t", type);
        } catch (JSONException ignored) {
        }
        return o;
    }

    void go(String input) {
        try {
            send(msg("go").put("q", input));
        } catch (JSONException ignored) {
        }
    }

    void nav(String action) {
        try {
            send(msg("nav").put("a", action));
        } catch (JSONException ignored) {
        }
    }

    void tab(int index) {
        try {
            send(msg("tab").put("i", index));
        } catch (JSONException ignored) {
        }
    }

    void move(float dx, float dy) {
        carryX += dx;
        carryY += dy;
        if (Math.abs(carryX) < 1 && Math.abs(carryY) < 1) return;
        try {
            send(msg("move").put("dx", Math.round(carryX)).put("dy", Math.round(carryY)));
        } catch (JSONException ignored) {
        }
        carryX -= Math.round(carryX);
        carryY -= Math.round(carryY);
    }

    void click() {
        send(msg("click"));
    }

    void scroll(float px) {
        try {
            send(msg("scroll").put("px", px));
        } catch (JSONException ignored) {
        }
    }

    void type(String text) {
        try {
            send(msg("type").put("s", text));
        } catch (JSONException ignored) {
        }
    }

    void key(int code) {
        try {
            send(msg("key").put("code", code));
        } catch (JSONException ignored) {
        }
    }

    // ---------- helpers ----------

    private byte[] asset(String name) throws IOException {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            return buf.toByteArray();
        }
    }

    private static String sha256(byte[] data) {
        try {
            StringBuilder sb = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return "";
        }
    }
}
