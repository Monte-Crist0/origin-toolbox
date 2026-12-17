package io.github.montecrist0.toolbox;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class CheckJob extends JobService {
    @Override
    public boolean onStartJob(final JobParameters params) {
        if (params.getJobId() == Checks.JOB_CHARGE) {
            // On the charger: note it and stay "running" until Android stops the job, which it
            // does the moment the charger comes out (or after its time limit; then it starts again).
            new Thread(() -> BatteryLog.record(this)).start();
            return true;
        }
        new Thread(() -> {
            if (params.getJobId() == Checks.JOB_BATTERY) {
                BatteryLog.record(this);
            } else if (params.getJobId() == Checks.JOB_DNS) {
                AdBlock.checkNetwork(this);
            } else if (params.getJobId() == Checks.JOB_POWER) {
                try {
                    PowerCamera.check(this, "кнопка питания изменилась");
                } finally {
                    Checks.watchPowerSwitch(this);
                }
            } else {
                Checks.runAll(this, "проверка", false);
            }
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        if (params.getJobId() == Checks.JOB_CHARGE) {
            new Thread(() -> {
                BatteryLog.record(this); // unplugged now, or still plugged after a time limit
                Checks.watchCharging(this);
            }).start();
        }
        return false;
    }
}
