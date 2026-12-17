package io.github.montecrist0.toolbox;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;

/** Everything the toolbox does in the background, in one place. */
final class Checks {
    private static final int JOB_SOON = 1;
    private static final int JOB_HOURLY = 2;
    /** Fires as soon as vivo's double-press switch changes (see PowerCamera). */
    static final int JOB_POWER = 3;
    /** A network came up while ad blocking is on (see AdBlock.checkNetwork). */
    static final int JOB_DNS = 4;
    /** Every 15 minutes: one battery reading for "С последней зарядки" (see BatteryLog). */
    static final int JOB_BATTERY = 5;
    /**
     * Runs while the phone is on the charger: Android starts it when the charger goes in and stops
     * it when it comes out, which gives both moments exactly (apps don't get the plug broadcasts
     * in the background). Costs nothing on battery: it can't run there.
     */
    static final int JOB_CHARGE = 6;

    private Checks() {}

    static void runAll(Context c, String reason, boolean forceAssistant) {
        if (Perms.canWriteSettings(c)) {
            AssistantGuard.run(c, reason, forceAssistant);
        } else {
            AssistantHint.check(c, reason); // installed without adb: remind instead of fixing
        }
        try {
            PowerCamera.check(c, reason);
        } catch (Exception e) {
            History.add(c, reason + ": кнопка питания: ошибка " + e);
        }
        SettingsWatch.check(c, false);
        Setup.prefs(c).edit().putLong("last_check", System.currentTimeMillis()).apply();
    }

    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        ComponentName job = new ComponentName(c, CheckJob.class);
        // One more pass shortly after boot, in case vivo rewrites something late.
        js.schedule(new JobInfo.Builder(JOB_SOON, job)
                .setMinimumLatency(60_000)
                .setOverrideDeadline(120_000)
                .build());
        // Hourly: a settings read of a few milliseconds; writes only when something changed.
        if (js.getPendingJob(JOB_HOURLY) == null) {
            js.schedule(new JobInfo.Builder(JOB_HOURLY, job)
                    .setPeriodic(60 * 60_000L)
                    .setPersisted(true)
                    .build());
        }
        // The shortest period Android allows; the job only reads the battery broadcast.
        if (js.getPendingJob(JOB_BATTERY) == null) {
            js.schedule(new JobInfo.Builder(JOB_BATTERY, job)
                    .setPeriodic(15 * 60_000L)
                    .setPersisted(true)
                    .build());
        }
        if (js.getPendingJob(JOB_CHARGE) == null) watchCharging(c);
        watchPowerSwitch(c);
        AdBlock.watch(c);
    }

    static void watchCharging(Context c) {
        c.getSystemService(JobScheduler.class).schedule(
                new JobInfo.Builder(JOB_CHARGE, new ComponentName(c, CheckJob.class))
                        .setRequiresCharging(true)
                        .setPersisted(true)
                        .build());
    }

    /**
     * A one-shot job that runs when the double-press switch is written, so a switch turned off
     * by the system comes back within seconds, without keeping Toolbox running. Re-armed each run.
     */
    static void watchPowerSwitch(Context c) {
        c.getSystemService(JobScheduler.class).schedule(
                new JobInfo.Builder(JOB_POWER, new ComponentName(c, CheckJob.class))
                        .addTriggerContentUri(new JobInfo.TriggerContentUri(
                                Settings.System.getUriFor(PowerCamera.K_SWITCH), 0))
                        .setTriggerContentUpdateDelay(300)
                        .setTriggerContentMaxDelay(1500)
                        .build());
    }
}
