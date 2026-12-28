package io.github.montecrist0.toolbox;

import android.app.job.JobParameters;
import android.app.job.JobService;

public class CheckJob extends JobService {
    @Override
    public boolean onStartJob(final JobParameters params) {
        if (Checks.dropOldJob(this, params.getJobId())) return false;
        new Thread(() -> {
            if (params.getJobId() == Checks.JOB_DNS) {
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
        return false;
    }
}
