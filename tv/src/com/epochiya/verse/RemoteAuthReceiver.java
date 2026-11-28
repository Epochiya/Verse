package com.epochiya.verse;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Verse Remote sends a fresh random token here over ADB before each session:
 * am broadcast -n com.epochiya.verse/.RemoteAuthReceiver --es token ...
 * The manifest requires the DUMP permission, which the ADB shell has and ordinary apps cannot get.
 */
public class RemoteAuthReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String token = intent.getStringExtra("token");
        if (token != null && token.length() >= 24) {
            RemoteServer.setToken(token);
            setResultData("ok");
        }
    }
}
