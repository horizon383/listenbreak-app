package com.dsh.listenbreak;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 周报闹钟的接收器。 */
public class DigestReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        WeeklyDigest.runPreviousWeek(c);
    }
}
