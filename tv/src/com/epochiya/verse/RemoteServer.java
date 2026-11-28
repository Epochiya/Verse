package com.epochiya.verse;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Lets Verse Remote drive the browser. Listens on 127.0.0.1 only, so it is unreachable from the network;
 * the phone reaches it through its ADB connection to the TV. Every session must first present the one-time
 * token that the phone handed to {@link RemoteAuthReceiver} (which only the ADB shell can call), so other
 * apps on the TV can't control the browser either.
 *
 * Protocol: one JSON object per line. Phone → TV: {"t":"auth","token":..}, {"t":"go","q":..},
 * {"t":"nav","a":"back|forward|reload|home|newtab|closetab|shields"}, {"t":"tab","i":n},
 * {"t":"move","dx":..,"dy":..}, {"t":"click"}, {"t":"scroll","px":..}, {"t":"type","s":..}, {"t":"key","code":n}.
 * TV → phone: {"t":"state",...} after every change.
 */
final class RemoteServer {
    static final int PORT = 38300;

    interface Commands {
        void go(String input);

        void navigate(String action);

        void selectTab(int index);

        void pointer(float dx, float dy);

        void click();

        void scroll(float pixels);

        void type(String text);

        void key(int keyCode);

        String state();
    }

    private static volatile String token;

    static void setToken(String t) {
        token = t;
    }

    private final Commands commands;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile ServerSocket server;
    private volatile OutputStream client;

    RemoteServer(Commands commands) {
        this.commands = commands;
    }

    void start() {
        Thread t = new Thread(this::serve, "verse-remote");
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
    }

    /** Sends the current state to a connected phone (call on the UI thread). */
    void pushState() {
        OutputStream out = client;
        if (out == null) return;
        String json = commands.state() + "\n";
        new Thread(() -> {
            try {
                synchronized (RemoteServer.this) {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
            } catch (IOException ignored) {
            }
        }).start();
    }

    private void serve() {
        try {
            server = new ServerSocket(PORT, 2, InetAddress.getByName("127.0.0.1"));
            while (!server.isClosed()) {
                try (Socket s = server.accept()) {
                    s.setTcpNoDelay(true);
                    handle(s);
                } catch (IOException ignored) {
                    // client left
                } finally {
                    client = null;
                }
            }
        } catch (IOException ignored) {
            // port busy or server closed
        }
    }

    private void handle(Socket s) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
        String first = in.readLine();
        String expected = token;
        try {
            JSONObject auth = new JSONObject(first == null ? "{}" : first);
            if (expected == null || !"auth".equals(auth.optString("t")) || !expected.equals(auth.optString("token"))) return;
        } catch (JSONException e) {
            return;
        }
        client = s.getOutputStream();
        main.post(this::pushState);
        String line;
        while ((line = in.readLine()) != null) {
            final JSONObject m;
            try {
                m = new JSONObject(line);
            } catch (JSONException e) {
                continue;
            }
            main.post(() -> dispatch(m));
        }
    }

    private void dispatch(JSONObject m) {
        switch (m.optString("t")) {
            case "go": commands.go(m.optString("q")); break;
            case "nav": commands.navigate(m.optString("a")); break;
            case "tab": commands.selectTab(m.optInt("i", -1)); break;
            case "move": commands.pointer((float) m.optDouble("dx", 0), (float) m.optDouble("dy", 0)); break;
            case "click": commands.click(); break;
            case "scroll": commands.scroll((float) m.optDouble("px", 0)); break;
            case "type": commands.type(m.optString("s")); break;
            case "key": commands.key(m.optInt("code")); break;
            case "state": pushState(); break;
            default: break;
        }
    }
}
