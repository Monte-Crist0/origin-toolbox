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
        if (MsgListener.active(c)) {
            try {
                // vivo sometimes unbinds listeners after an update or a kill; ask for it back.
                MsgListener.rebind(c);
                MediaSaver.scanAll(c);
                MsgStore.get(c).tidy();
            } catch (Exception e) {
                History.add(c, reason + ": сообщения: ошибка " + e);
            }
        }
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
        watchPowerSwitch(c);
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
