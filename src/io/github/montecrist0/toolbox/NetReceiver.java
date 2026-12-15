package io.github.montecrist0.toolbox;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

/** Woken by the system when a network comes up (see AdBlock.watch); checks it a bit later. */
public class NetReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!AdBlock.wanted(c)) return;
        c.getSystemService(JobScheduler.class).schedule(
                new JobInfo.Builder(Checks.JOB_DNS, new ComponentName(c, CheckJob.class))
                        .setMinimumLatency(20_000)
                        .build());
    }
}
