package io.github.montecrist0.toolbox;

import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;

/**
 * Closes the notification shade / control center without opening any screen.
 *
 * StatusBarManager.collapsePanels() is hidden from apps, so this sends the same request as a raw
 * binder call: IStatusBarService.collapsePanels(), which needs only EXPAND_STATUS_BAR (a normal
 * permission). Its transaction code is 2 in AOSP (expandNotificationsPanel is 1); checked on
 * OriginOS 17 with `service call statusbar 1` / `2`.
 */
final class Shade {
    private static final String DESCRIPTOR = "com.android.internal.statusbar.IStatusBarService";

    private Shade() {}

    /** @return true if the shade was asked to close */
    static boolean collapse() {
        // expandNotificationsPanel / collapsePanels have been methods 1 and 2 for many releases.
        if (Build.VERSION.SDK_INT < 28) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            IBinder b = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "statusbar");
            if (b == null || !DESCRIPTOR.equals(b.getInterfaceDescriptor())) return false;
            data.writeInterfaceToken(DESCRIPTOR);
            b.transact(2, data, reply, 0);
            reply.readException();
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
