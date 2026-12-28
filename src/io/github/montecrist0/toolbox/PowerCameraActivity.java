package io.github.montecrist0.toolbox;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.Toast;

/**
 * Invisible screen that vivo's power-button double press lands in (see {@link PowerCamera}).
 * It opens the chosen app at once and closes. The camera opens over the lock screen without
 * unlocking (the secure camera, like the lock-screen shortcut); any other app first asks to
 * unlock (face or fingerprint), then opens.
 */
public class PowerCameraActivity extends Activity {

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        }
        if (getIntent().getBooleanExtra(PowerCamera.EXTRA_SETUP, false)) {
            // Came from the "Always" picker that Toolbox opened: just confirm, open nothing.
            Toast.makeText(getApplicationContext(), "Готово. Двойное нажатие откроет: "
                    + PowerCamera.targetLabel(this), Toast.LENGTH_LONG).show();
            History.add(this, "двойное нажатие питания теперь идёт в Toolbox");
            close();
            return;
        }
        if (!PowerCamera.enabled(this)) { // turned off in Toolbox: the press does nothing
            close();
            return;
        }

        String pkg = PowerCamera.target(this);
        if (pkg.isEmpty()) {
            report(openCamera());
            close();
            return;
        }
        Intent app = getPackageManager().getLaunchIntentForPackage(pkg);
        app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override
                public void onDismissSucceeded() {
                    report(start(app));
                    close();
                }

                @Override
                public void onDismissCancelled() {
                    close();
                }

                @Override
                public void onDismissError() {
                    // Can't ask for unlock from here: start it anyway, it shows after unlocking.
                    report(start(app));
                    close();
                }
            });
            return;
        }
        report(start(app));
        close();
    }

    private void close() {
        if (isFinishing()) return;
        finish();
        if (Build.VERSION.SDK_INT < 34) overridePendingTransition(0, 0);
    }

    private void report(String err) {
        if (err == null) return;
        String what = PowerCamera.targetLabel(this);
        Toast.makeText(getApplicationContext(), what + " не открылось: " + err, Toast.LENGTH_LONG).show();
        History.add(this, "двойное нажатие питания: " + what + " не открылось: " + err);
    }

    private String start(Intent i) {
        try {
            startActivity(i);
            return null;
        } catch (Exception e) {
            return e.getMessage();
        }
    }

    private String openCamera() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        boolean locked = km != null && km.isKeyguardLocked();
        Intent cam;
        if (locked) {
            cam = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE);
        } else {
            // The launcher entry resumes the camera as the user left it; the STILL_IMAGE action
            // goes through an extra trampoline activity on vivo.
            cam = getPackageManager().getLaunchIntentForPackage(PowerCamera.CAMERA_PKG);
            if (cam == null) {
                cam = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
            } else {
                // A photo opened from the camera's thumbnail (vivo Gallery) sits on top of the
                // viewfinder in the camera's task. Clear it, so the press always lands in the
                // viewfinder; SINGLE_TOP keeps the running camera instead of restarting it.
                cam.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            }
        }
        cam.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Intent own = new Intent(cam).setPackage(PowerCamera.CAMERA_PKG);
        if (start(own) == null) return null;
        return start(cam); // another camera app
    }
}
