package io.github.montecrist0.toolbox;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.ComponentName;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

import java.util.HashMap;
import java.util.Map;

/**
 * Holding the power button or the bottom bar opens Gemini or Circle to Search instead of vivo's
 * assistant.
 *
 * On Chinese OriginOS the firmware starts vivo's assistant by package name after about 0.5 s, and
 * nothing can take its place. So this service waits for the assistant's window, closes it with
 * Back and opens Google. It only learns which app opened a window (see res/xml/hold_service.xml):
 * reading what is on screen is not requested.
 *
 * The button and the bar open the very same window. They are told apart by the finger: the bar
 * needs a touch about half a second earlier, the button needs none.
 */
public class HoldService extends AccessibilityService {
    private static final String TAG = "ToolboxHold";
    static final String VIVO = "com.vivo.ai.copilot";
    /** The assistant's own permission prompt, shown instead of the panel until it is answered. */
    private static final String PERMISSION = ".PermissionActivity";
    /** One hold produces several window events. */
    private static final long SAME_HOLD_MS = 1200;
    /** A hold of the button this soon after the last one asks for the power menu. */
    private static final long SECOND_HOLD_MS = 4000;
    /** A finger still lying on the bar can bring one more window event, seen 1.65 s later. */
    private static final long SAME_TOUCH_MS = 5000;
    /**
     * The window event comes about 30 ms before the window takes focus. Back sent at once would
     * go to the app underneath, so wait for the focus first.
     */
    private static final long FOCUS_MS = 80;
    /** Lets the closed window give up focus before the next one opens. */
    private static final long SETTLE_MS = 90;
    /** Circle to Search takes a picture of the screen: vivo's panel has to fade out of it. */
    private static final long SETTLE_CTS_MS = 300;
    /**
     * How long before the panel the finger went down on the bar: 640-700 ms as measured. Kept
     * narrow, or a swipe just before pressing the button passes for the bar.
     */
    private static final long BAR_MIN_MS = 500;
    private static final long BAR_MAX_MS = 850;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Boolean> activities = new HashMap<>();
    private long lastHold;
    /** The last hold of the button opened something, so the next one may open the power menu. */
    private boolean powerHandled;
    private View touchProbe;
    private long lastTouch;
    /** The touch of the last hold of the bar. */
    private long barTouch;

    @Override
    protected void onServiceConnected() {
        Log.i(TAG, "connected");
        Hold.expect(this, true);
        addProbe();
    }

    /**
     * One transparent pixel that is told "a finger went down somewhere", without the place or the
     * app.
     */
    private void addProbe() {
        if (touchProbe != null) return;
        WindowManager wm = getSystemService(WindowManager.class);
        View v = new View(this);
        v.setOnTouchListener((view, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) lastTouch = SystemClock.elapsedRealtime();
            return false;
        });
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSPARENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.setTitle("ToolboxHold");
        try {
            wm.addView(v, p);
            touchProbe = v;
        } catch (RuntimeException e) {
            Log.w(TAG, "no touch probe", e);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        if (e.getPackageName() == null || !VIVO.contentEquals(e.getPackageName())) return;
        String cls = String.valueOf(e.getClassName());
        long now = SystemClock.elapsedRealtime();
        long since = now - lastHold;
        // The assistant's ordinary screens (its app, its settings) are opened on purpose.
        if (isActivity(cls) && !cls.endsWith(PERMISSION)) return;
        if (getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        if (lastHold != 0 && since < SAME_HOLD_MS) return;

        long touched = lastTouch == 0 ? -1 : now - lastTouch;
        if (barTouch != 0 && barTouch == lastTouch && since < SAME_TOUCH_MS) {
            Log.i(TAG, "same touch, ignored");
            return;
        }
        boolean bar = touchProbe != null && touched >= BAR_MIN_MS && touched <= BAR_MAX_MS;
        String action = Hold.action(this, bar ? Hold.BAR : Hold.POWER);
        boolean menu = !bar && powerHandled && since < SECOND_HOLD_MS;
        Log.i(TAG, (bar ? "bar" : "power") + ", touch " + touched + " ms ago: "
                + (menu ? "power menu" : action));
        lastHold = now;
        barTouch = bar ? lastTouch : 0;
        powerHandled = !bar && !menu && !Hold.VIVO.equals(action);
        if (Hold.VIVO.equals(action)) return;

        handler.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_BACK), FOCUS_MS);
        boolean cts = Hold.CTS.equals(action);
        handler.postDelayed(() -> {
            if (menu) {
                performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
                return;
            }
            String error = cts ? Cts.trigger(this) : Cts.openAssistant();
            if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        }, FOCUS_MS + (cts && !menu ? SETTLE_CTS_MS : SETTLE_MS));
    }

    private boolean isActivity(String cls) {
        Boolean known = activities.get(cls);
        if (known == null) {
            try {
                getPackageManager().getActivityInfo(new ComponentName(VIVO, cls), 0);
                known = true;
            } catch (Exception e) {
                known = false;
            }
            activities.put(cls, known);
        }
        return known;
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (touchProbe != null) {
            getSystemService(WindowManager.class).removeView(touchProbe);
            touchProbe = null;
        }
        super.onDestroy();
    }
}
