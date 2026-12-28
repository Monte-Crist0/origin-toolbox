package io.github.montecrist0.toolbox;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;

/**
 * Opens Google's Circle to Search directly, so no MiCTS is needed.
 *
 * Asks the system's voice interaction service to show the assistant session with the flags
 * Circle to Search uses: IVoiceInteractionManagerService.showSessionFromSession(null, args, 7,
 * tag). The call is sent as a raw binder transaction, which needs no hidden-API workaround.
 * Google must be the default assistant for it to work.
 */
final class Cts {
    private static final String DESCRIPTOR = "com.android.internal.app.IVoiceInteractionManagerService";

    private Cts() {}

    /** showSessionFromSession's transaction code; the hidden constant is blocked for apps. */
    private static int transactionCode() {
        try {
            java.lang.reflect.Field f = Class.forName(DESCRIPTOR + "$Stub")
                    .getDeclaredField("TRANSACTION_showSessionFromSession");
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable ignored) {
        }
        // showSession, deliverNewSession, showSessionFromSession: the third method of the AIDL
        // interface since Android 5. Checked on OriginOS 17 (Android 17).
        return Build.VERSION.SDK_INT >= 28 ? 3 : -1;
    }

    /** @return null on success, else a short explanation for the user */
    static String trigger(Context context) {
        Bundle args = new Bundle();
        args.putInt("omni.entry_point", 1);
        return show(args);
    }

    /** Opens the assistant itself (Gemini), the way holding the power button does on Pixel. */
    static String openAssistant() {
        Bundle args = new Bundle();
        args.putInt("invocation_type", 6); // power button long press
        return show(args);
    }

    private static String show(Bundle args) {
        Parcel data = null;
        Parcel reply = null;
        try {
            int code = transactionCode();
            if (code < 0) return "Эта версия Android пока не поддерживается.";
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "voiceinteraction");
            if (binder == null || !DESCRIPTOR.equals(binder.getInterfaceDescriptor())) {
                return "Служба ассистента недоступна.";
            }

            args.putLong("invocation_time_ms", SystemClock.elapsedRealtime());

            data = Parcel.obtain();
            reply = Parcel.obtain();
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeStrongBinder(null);      // IBinder token
            data.writeInt(1);                  // the Bundle is present
            args.writeToParcel(data, 0);       // Bundle sessionArgs
            data.writeInt(7);                  // SHOW_WITH_ASSIST | SHOW_WITH_SCREENSHOT | SHOW_SOURCE_ASSIST_GESTURE
            if (Build.VERSION.SDK_INT >= 34) {
                data.writeString("hyperOS_home"); // attributionTag (Android 14+), the one known to work
            }
            binder.transact(code, data, reply, 0);
            reply.readException();
            if (reply.readInt() != 0) return null;
            return "Google не ответил – похоже, ассистента нужно переподключить.";
        } catch (Throwable t) {
            return "Не получилось: " + t.getClass().getSimpleName();
        } finally {
            if (data != null) data.recycle();
            if (reply != null) reply.recycle();
        }
    }
}
