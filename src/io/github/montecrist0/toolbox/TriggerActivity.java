package io.github.montecrist0.toolbox;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * Invisible screen that opens Circle to Search and closes.
 *
 * On vivo the assistant session only appears once the window transitions around the calling
 * activity have settled, so it fires when its own (invisible) window has finished appearing and
 * closes when Circle to Search covers it.
 */
public class TriggerActivity extends Activity {
    static final String EXTRA_DELAY = "delay";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean fired;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        }
    }

    @Override
    public void onEnterAnimationComplete() {
        super.onEnterAnimationComplete();
        if (fired || isFinishing()) return;
        fired = true;
        int delay = Math.max(0, getIntent().getIntExtra(EXTRA_DELAY, 0));
        handler.postDelayed(this::fire, delay);
    }

    private void fire() {
        String err = Cts.trigger(getApplicationContext());
        if (err != null) {
            Toast.makeText(getApplicationContext(), err + " Откройте Origin Toolbox – там будет подсказка.",
                    Toast.LENGTH_LONG).show();
            History.add(this, "Circle to Search не запустился: " + err);
            close();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!isFinishing()) close(); // Circle to Search is on top now
    }

    private void close() {
        finish();
        if (Build.VERSION.SDK_INT < 34) overridePendingTransition(0, 0);
    }

    /** Intent for launching Circle to Search, with an optional wait (e.g. for the shade to close). */
    static Intent intent(android.content.Context c, int delayMs) {
        return new Intent(c, TriggerActivity.class)
                .putExtra(EXTRA_DELAY, delayMs)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}
