package io.github.montecrist0.toolbox;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(final Context context, Intent intent) {
        final boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction());
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                if (boot) KeepAwake.onBoot(context);
                BatteryLog.record(context);
                // After a boot always rebind the assistant: it can be dead even when the
                // settings were already corrected.
                Checks.runAll(context, boot ? "загрузка" : "обновление приложения", boot);
                Checks.schedule(context);
            } finally {
                pending.finish();
            }
        }).start();
    }
}
