package com.povalights;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())
                && c.getSharedPreferences("p", Context.MODE_PRIVATE).getBoolean("enabled", false)) {
            LedService.start(c, null);
        }
    }
}
