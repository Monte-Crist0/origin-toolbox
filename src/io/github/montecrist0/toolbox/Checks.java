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
    /** Battery logging of 4.4-4.6, removed in 4.7. The jobs were persisted, so cancel them. */
    private static final int[] OLD_JOBS = {5, 6};

    /** True if the job is one of the removed ones; it is cancelled then. */
    static boolean dropOldJob(Context c, int id) {
        for (int old : OLD_JOBS) {
            if (id == old) {
                c.getSystemService(JobScheduler.class).cancel(id);
                return true;
            }
        }
        return false;
    }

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
        for (int id : OLD_JOBS) js.cancel(id);
        watchPowerSwitch(c);
        AdBlock.watch(c);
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
