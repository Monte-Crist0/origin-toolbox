package io.github.montecrist0.toolbox;

import android.content.Context;
import android.content.pm.PackageManager;

final class Perms {
    private Perms() {}

    static boolean canWriteSettings(Context c) {
        return c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canNotify(Context c) {
        return c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED;
    }
}
