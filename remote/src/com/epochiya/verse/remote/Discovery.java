package com.epochiya.verse.remote;

import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Finds TVs with network debugging on by trying port 5555 across the phone's local networks,
 * including its own hotspot (where the TV is a client of the phone).
 */
final class Discovery {
    interface Callback {
        void onFound(String host);

        void onDone();
    }

    private static final int PORT = 5555;
    private static final int TIMEOUT_MS = 350;

    private Discovery() {
    }

    static void scan(Callback callback) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            ExecutorService pool = Executors.newFixedThreadPool(48);
            for (String host : candidates()) {
                pool.execute(() -> {
                    try (Socket s = new Socket()) {
                        s.connect(new InetSocketAddress(host, PORT), TIMEOUT_MS);
                        main.post(() -> callback.onFound(host));
                    } catch (IOException ignored) {
                    }
                });
            }
            pool.shutdown();
            try {
                pool.awaitTermination(60, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
            main.post(callback::onDone);
        }, "discovery").start();
    }

    /** Every address in each local /24, plus neighbouring /24s when the network is wider. */
    private static List<String> candidates() {
        Set<String> hosts = new LinkedHashSet<>();
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    byte[] b = a.getAddress();
                    int third = b[2] & 0xFF;
                    int spread = ia.getNetworkPrefixLength() >= 24 ? 0 : 2;
                    for (int t = Math.max(0, third - spread); t <= Math.min(255, third + spread); t++) {
                        for (int last = 1; last < 255; last++) {
                            String host = (b[0] & 0xFF) + "." + (b[1] & 0xFF) + "." + t + "." + last;
                            if (!host.equals(a.getHostAddress())) hosts.add(host);
                        }
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return new ArrayList<>(hosts);
    }
}
