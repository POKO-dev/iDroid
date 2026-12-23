// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Collections;

/** The iOS session's edge handle and its user-approved Android screen pinning. */
final class StayInIos extends FrameLayout {
    static final String PREF = MainActivity.PIN_SCREEN;
    static final String VOLUME_EXIT = "session-volume-exit";
    private static final String RIGHT = "session-handle-right", POSITION = "session-handle-position";
    private static final String SAVED = "stay-in-ios-state";
    private static final long FADE_DELAY_MS = 5000, CHECK_DELAY_MS = 1000;
    private static final float DIM_ALPHA = 0.35f;

    private final MainActivity activity;
    private final PanelView panel;
    private final Ui ui;
    private final SharedPreferences prefs, journal;
    private final int boot;
    private int persistedState = -1;
    private long persistedRequestAt = -1;
    private final ActivityManager manager;
    private final Runnable changed;
    private final Handle handle;
    private final FrameLayout guest;
    private final View shade;
    private final ScrollView menu;
    private final TextView status;
    private final Button action, close;
    private final Rect safe = new Rect();
    private int touchTop, touchBottom;
    private boolean enabled, configured, resumed;
    private Runnable afterExit;
    private final SessionPinning pin = new SessionPinning();
    private boolean right;
    private float position;
    private int problem;

    StayInIos(MainActivity activity, PanelView panel, View content, Bundle saved, Runnable changed) {
        super(activity);
        this.activity = activity;
        this.panel = panel;
        this.changed = changed;
        ui = new Ui(activity);
        prefs = activity.getSharedPreferences("panel", Context.MODE_PRIVATE);
        manager = activity.getSystemService(ActivityManager.class);
        migratePreferences(activity);
        journal = activity.getSharedPreferences("session-state", Context.MODE_PRIVATE);
        boot = Settings.Global.getInt(activity.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        configured = enabled = prefs.getBoolean(PREF, false);
        right = prefs.getBoolean(RIGHT, true);
        position = clamp(prefs.getFloat(POSITION, 0.35f));
        Bundle state = saved == null ? null : saved.getBundle(SAVED);
        if (state != null) {
            pin.restore(state.getInt("state"), state.getLong("request-at"));
        } else if (journal.getInt("task", -1) == activity.getTaskId()
                && journal.getInt("boot", -2) == boot) {
            pin.restore(journal.getInt("state", 0), journal.getLong("request-at", 0));
        }
        // Android, rather than a restored ownership flag, decides whether this task can unpin.
        enabled |= manager.getLockTaskModeState() == ActivityManager.LOCK_TASK_MODE_PINNED;
        // A gesture belongs to either the handle or iOS, including its later fingers.
        setMotionEventSplittingEnabled(false);
        guest = new FrameLayout(activity);
        guest.setMotionEventSplittingEnabled(false);
        guest.addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(guest, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        shade = new View(activity);
        shade.setBackgroundColor(ui.bg);
        shade.setAlpha(0.25f);
        shade.setVisibility(GONE);
        shade.setOnClickListener(v -> closeMenu());
        shade.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(shade, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        menu = new ScrollView(activity);
        menu.setFillViewport(false);
        menu.setBackground(ui.sheet(ui.dp(20)));
        menu.setElevation(ui.dp(8));
        menu.setVisibility(GONE);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(12));
        TextView title = ui.label(body, activity.getString(R.string.session_title), 20, ui.textPrimary);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        status = ui.text(body, "", 14, ui.textSecondary, 8);
        action = ui.button(body, "", v -> {
            if (pin.pinned || pin.exitRequested && !pin.released) leave();
            else {
                closeMenu();
                request();
            }
        });
        action.setSingleLine(false);
        action.setLayoutParams(new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        close = ui.button(body, activity.getString(R.string.session_close), v -> closeMenu());
        close.setSingleLine(false);
        menu.addView(body);
        addView(menu, new LayoutParams(ui.dp(320), LayoutParams.WRAP_CONTENT));

        handle = new Handle();
        addView(handle, new LayoutParams(ui.dp(32), ui.dp(72)));
        handle.setVisibility(enabled ? VISIBLE : GONE);
    }

    private static float clamp(float n) {
        return Float.isNaN(n) ? 0.35f : Math.max(0, Math.min(1, n));
    }

    static void migratePreferences(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("panel", Context.MODE_PRIVATE);
        if (prefs.contains("stay-in-ios")) {
            prefs.edit().putBoolean(PREF, prefs.getBoolean(PREF, false)
                    || prefs.getBoolean("stay-in-ios", false)).remove("stay-in-ios").apply();
        }
    }

    private void persist() {
        int state = pin.snapshot();
        if (state == persistedState && pin.requestAt == persistedRequestAt) return;
        journal.edit().putInt("task", activity.getTaskId()).putInt("boot", boot)
                .putInt("state", state).putLong("request-at", pin.requestAt).apply();
        persistedState = state;
        persistedRequestAt = pin.requestAt;
    }

    void save(Bundle out) {
        Bundle state = new Bundle();
        state.putInt("state", pin.snapshot());
        state.putLong("request-at", pin.requestAt);
        out.putBundle(SAVED, state);
        persist();
    }

    void resume() {
        resumed = true;
        boolean now = prefs.getBoolean(PREF, false);
        if (now != configured) {
            configured = now;
            if (now) {
                enabled = true;
                if (!pin.pinned) pin.reset();
                problem = 0;
            } else if (pin.pinned || pin.pending || manager.getLockTaskModeState()
                    == ActivityManager.LOCK_TASK_MODE_PINNED) {
                leave();
            } else {
                enabled = false;
                pin.release();
                changed.run();
            }
        }
        if (!prefs.getBoolean(VOLUME_EXIT, false)) exitKey.cancel();
        refresh();
        checkSoon();
        handle.wake();
    }

    void pause() {
        resumed = false;
        exitKey.cancel();
        pin.focusChanged(false, SystemClock.uptimeMillis());
        removeCallbacks(check);
        hideMenu();
        handle.cancelGesture();
        handle.rest();
    }

    void focusChanged(boolean focused) {
        pin.focusChanged(focused, SystemClock.uptimeMillis());
        if (focused && resumed) {
            handle.wake();
            checkSoon();
        } else if (!focused) {
            exitKey.cancel();
            handle.cancelGesture();
            handle.rest();
        }
    }

    void modeChanged() {
        if (!available()) exitKey.cancel();
        refresh();
        changed.run();
        checkSoon();
    }

    boolean showAndroidBars() {
        return enabled && (pin.released || pin.exitRequested);
    }

    boolean protecting() {
        return enabled && (pin.pinned || pin.pending || pin.ending || !pin.released);
    }

    boolean guestTakesEdges() {
        return available() && protecting() && !showAndroidBars();
    }

    private void layoutGuest() {
        boolean protectedEdges = guestTakesEdges();
        // Keep the visible iOS rims away from Android's gesture zones. Coordinate
        // remapping cannot recover a swipe Android cancels before iOS receives it.
        // Leave a small landing area even when hidden bars report zero insets.
        int minimum = ui.dp(24);
        guest.setPadding(0, protectedEdges ? Math.max(minimum, touchTop) : 0,
                0, protectedEdges ? Math.max(minimum, touchBottom) : 0);
    }

    private boolean available() {
        return resumed && !activity.isFinishing() && !activity.isDestroyed()
                && !activity.isInPictureInPictureMode() && !activity.isInMultiWindowMode();
    }

    private void checkSoon() {
        removeCallbacks(check);
        if (enabled && resumed) post(check);
    }

    private final Runnable check = new Runnable() {
        @Override public void run() {
            if (!enabled || !resumed) return;
            int state = manager.getLockTaskModeState();
            SessionPinning.Change result = pin.observe(state,
                    activity.hasWindowFocus(), SystemClock.uptimeMillis());
            if (result == SessionPinning.Change.CONFIRMED) {
                problem = 0;
                changed.run();
                if (pin.exitRequested && state == ActivityManager.LOCK_TASK_MODE_PINNED) leave();
            } else if (result == SessionPinning.Change.UNPINNED) {
                problem = 0;
                changed.run();
            } else if (result == SessionPinning.Change.DECLINED) {
                problem = R.string.session_not_pinned;
                changed.run();
                openMenu();
            } else if (result == SessionPinning.Change.EXIT_FAILED) {
                problem = R.string.session_exit_failed;
                changed.run();
                openMenu();
            }
            refresh();
            if (!pin.pinned && !pin.pending && !pin.ending && afterExit != null
                    && available() && activity.hasWindowFocus()) {
                Runnable next = afterExit;
                afterExit = null;
                hideMenu();
                next.run();
            }
            if (configured && !pin.attempted && !pin.released && available()
                    && activity.hasWindowFocus()) request();
            removeCallbacks(this);
            if (enabled && resumed) postDelayed(this, CHECK_DELAY_MS);
        }
    };

    void toggle() {
        enabled = true;
        if (isPinned() || pin.pending) leave();
        else request();
    }

    private boolean isPinned() {
        return manager.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE;
    }

    void leaveThen(Runnable next) {
        if (!isPinned() && !pin.pending) {
            pin.release();
            refresh();
            changed.run();
            next.run();
            return;
        }
        afterExit = next;
        leave();
    }

    private final SessionExitKey exitKey = new SessionExitKey() {
        @Override void delay(boolean start) {
            removeCallbacks(this);
            if (start) postDelayed(this, HOLD_MS);
        }
        @Override void exit() {
            if (!enabled || !available() || !activity.hasWindowFocus()) {
                cancel();
                return;
            }
            activity.cancelVolumeKeys();
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            leave();
        }
    };

    boolean volumeKey(KeyEvent event) {
        int key = event.getKeyCode();
        if (key != KeyEvent.KEYCODE_VOLUME_DOWN && key != KeyEvent.KEYCODE_VOLUME_UP) return false;
        if (!enabled || !prefs.getBoolean(VOLUME_EXIT, false)) {
            exitKey.cancel();
            return false;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN && event.getAction() != KeyEvent.ACTION_UP) return false;
        return exitKey.handle(key == KeyEvent.KEYCODE_VOLUME_UP,
                event.getAction() == KeyEvent.ACTION_DOWN, event.isCanceled());
    }

    private void request() {
        if (!enabled || !available() || !activity.hasWindowFocus()) return;
        KeyguardManager keyguard = activity.getSystemService(KeyguardManager.class);
        if (keyguard != null && keyguard.isKeyguardLocked()) return;
        pin.attempted = true;
        pin.released = pin.exitRequested = false;
        problem = 0;
        int state = manager.getLockTaskModeState();
        if (state != ActivityManager.LOCK_TASK_MODE_NONE) {
            pin.pinned = true;
            refresh();
            changed.run();
            return;
        }
        panel.cancelTouches();
        pin.request(SystemClock.uptimeMillis());
        try {
            // Android shows its own confirmation; the app never answers it for the user.
            activity.startLockTask();
        } catch (IllegalStateException | SecurityException e) {
            pin.pending = false;
            pin.released = true;
            problem = R.string.session_not_pinned;
            android.util.Log.w("iDroid", "Screen pinning unavailable", e);
        }
        refresh();
        changed.run();
        checkSoon();
    }

    private boolean stopPin() {
        try {
            // An explicit user exit may recover from lost state. Android enforces the
            // caller's task/UID ownership; administrator locks are never stopped here.
            int state = manager.getLockTaskModeState();
            if (state == ActivityManager.LOCK_TASK_MODE_PINNED) {
                activity.stopLockTask();
                return true;  // Android may finish the transition after this call returns.
            }
            if (state == ActivityManager.LOCK_TASK_MODE_NONE) {
                pin.ownsPin = false;
                return true;
            }
            return false;
        } catch (IllegalStateException | SecurityException e) {
            android.util.Log.w("iDroid", "Could not stop screen pinning", e);
            return false;
        }
    }

    private void leave() {
        enabled = true;
        panel.cancelTouches();
        panel.backEnd(false);
        pin.beginRelease(SystemClock.uptimeMillis());
        problem = 0;
        changed.run();  // Stop re-hiding Android bars even if native unpinning needs a retry.
        openMenu();
        if (!stopPin()) {
            pin.ending = false;
            problem = R.string.session_exit_failed;
        }
        refresh();
        checkSoon();
    }

    private void refresh() {
        persist();
        layoutGuest();
        boolean visible = enabled && available();
        handle.setVisibility(visible ? VISIBLE : GONE);
        if (!visible) {
            hideMenu();
            handle.cancelGesture();
            handle.rest();
        }
        boolean managed = manager.getLockTaskModeState() == ActivityManager.LOCK_TASK_MODE_LOCKED;
        int message = managed ? R.string.session_managed : problem != 0 ? problem
                : pin.ending ? R.string.session_leaving : pin.pending ? R.string.session_waiting
                : pin.pinned ? R.string.session_active : R.string.session_inactive;
        status.setText(message);
        action.setText(problem == R.string.session_exit_failed ? R.string.session_retry
                : pin.pinned ? R.string.session_show_android : R.string.stay_in_ios);
        close.setEnabled(!pin.ending);
        action.setEnabled(!managed && !pin.pending && !pin.ending);
        handle.setContentDescription(activity.getString(managed ? R.string.session_managed
                : pin.pinned ? R.string.session_handle_active : R.string.session_handle_inactive));
        if (Build.VERSION.SDK_INT >= 29) handle.updateExclusion();
        panel.reserveSessionGestureSpace(visible ? handle.getMeasuredHeight() : 0, right);
    }

    private void openMenu() {
        if (!enabled || !available()) return;
        panel.cancelTouches();
        panel.backEnd(false);
        getChildAt(0).setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        shade.setVisibility(VISIBLE);
        menu.setVisibility(VISIBLE);
        handle.wake();
        refresh();
        requestLayout();
        action.requestFocus();
        menu.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
    }

    boolean menuOpen() {
        return menu.getVisibility() == VISIBLE;
    }

    boolean closeMenu() {
        if (!menuOpen()) return false;
        if (pin.ending) return true;
        hideMenu();
        return true;
    }

    private void hideMenu() {
        shade.setVisibility(GONE);
        menu.setVisibility(GONE);
        getChildAt(0).setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        handle.wake();
    }

    @Override protected void onDetachedFromWindow() {
        afterExit = null;
        removeCallbacks(check);
        handle.cancelGesture();
        handle.rest();
        exitKey.cancel();
        panel.reserveSessionGestureSpace(0, right);
        super.onDetachedFromWindow();
    }

    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets bars = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
            safe.set(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
            android.graphics.Insets touch = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.systemGestures()
                            | WindowInsets.Type.mandatorySystemGestures() | WindowInsets.Type.displayCutout());
            touchTop = touch.top;
            touchBottom = touch.bottom;
        } else {
            safe.set(insets.getStableInsetLeft(), insets.getStableInsetTop(),
                    insets.getStableInsetRight(), insets.getStableInsetBottom());
            if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                android.view.DisplayCutout cutout = insets.getDisplayCutout();
                safe.left = Math.max(safe.left, cutout.getSafeInsetLeft());
                safe.top = Math.max(safe.top, cutout.getSafeInsetTop());
                safe.right = Math.max(safe.right, cutout.getSafeInsetRight());
                safe.bottom = Math.max(safe.bottom, cutout.getSafeInsetBottom());
            }
            touchTop = safe.top;
            touchBottom = safe.bottom;
            if (Build.VERSION.SDK_INT >= 29) {
                android.graphics.Insets gestures = insets.getSystemGestureInsets();
                android.graphics.Insets mandatory = insets.getMandatorySystemGestureInsets();
                touchTop = Math.max(touchTop, Math.max(gestures.top, mandatory.top));
                touchBottom = Math.max(touchBottom, Math.max(gestures.bottom, mandatory.bottom));
            }
        }
        layoutGuest();
        requestLayout();
        return super.onApplyWindowInsets(insets);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        super.onMeasure(widthSpec, heightSpec);
        int width = Math.max(0, getMeasuredWidth() - safe.left - safe.right - ui.dp(64));
        int height = Math.max(0, getMeasuredHeight() - safe.top - safe.bottom - ui.dp(32));
        menu.measure(MeasureSpec.makeMeasureSpec(Math.min(ui.dp(320), width), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST));
    }

    private int handleTop() {
        return safe.top + ui.dp(24);
    }

    private int handleTravel() {
        return Math.max(0, getHeight() - safe.bottom - ui.dp(24) - handle.getMeasuredHeight() - handleTop());
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int x = right ? getWidth() - safe.right - handle.getMeasuredWidth() : safe.left;
        int y = handleTop() + Math.round(position * handleTravel());
        handle.layout(x, y, x + handle.getMeasuredWidth(), y + handle.getMeasuredHeight());
        int menuX = right ? x - ui.dp(8) - menu.getMeasuredWidth() : x + handle.getMeasuredWidth() + ui.dp(8);
        int menuY = Math.max(safe.top + ui.dp(16), Math.min(y,
                getHeight() - safe.bottom - ui.dp(16) - menu.getMeasuredHeight()));
        menu.layout(menuX, menuY, menuX + menu.getMeasuredWidth(), menuY + menu.getMeasuredHeight());
        if (Build.VERSION.SDK_INT >= 29) handle.updateExclusion();
        panel.reserveSessionGestureSpace(handle.getVisibility() == VISIBLE
                ? handle.getMeasuredHeight() : 0, right);
    }

    private final class Handle extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private boolean touching, dragging, moved, cancelled, dimAtDown, wasRight;
        private float downX, downY, wasPosition, dragOffset;

        Handle() {
            super(activity);
            setFocusable(true);
            setClickable(true);
            setLongClickable(true);
            setTooltipText(activity.getString(R.string.session_handle_hint));
        }

        private final Runnable fade = () -> {
            if (!dragging && !menuOpen() && !isAccessibilityFocused() && !hasFocus())
                animate().alpha(DIM_ALPHA).setDuration(250).start();
        };

        void wake() {
            rest();
            setAlpha(1);
            if (resumed && getVisibility() == VISIBLE) postDelayed(fade, FADE_DELAY_MS);
        }

        void rest() {
            removeCallbacks(fade);
            animate().cancel();
        }

        private final Runnable hold = () -> performLongClick();

        @Override public boolean performLongClick() {
            if (!touching) return performAccessibilityAction(R.id.session_move_side, null);
            if (menuOpen()) closeMenu();
            dragging = true;
            rest();
            setAlpha(1);
            int[] origin = new int[2];
            StayInIos.this.getLocationOnScreen(origin);
            dragOffset = downY - origin[1] - getTop();
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            return true;
        }

        @Override public boolean performClick() {
            super.performClick();
            openMenu();
            return true;
        }

        void cancelGesture() {
            removeCallbacks(hold);
            if (dragging) {
                right = wasRight;
                position = wasPosition;
                StayInIos.this.requestLayout();
            }
            dragging = false;
            touching = false;
            cancelled = true;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    touching = true;
                    dimAtDown = getAlpha() < 0.9f;
                    downX = event.getRawX();
                    downY = event.getRawY();
                    wasRight = right;
                    wasPosition = position;
                    dragging = moved = cancelled = false;
                    wake();
                    postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    cancelGesture();
                    wake();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (cancelled) return true;
                    float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
                    if (dragging) {
                        int[] origin = new int[2];
                        StayInIos.this.getLocationOnScreen(origin);
                        right = event.getRawX() - origin[0] >= StayInIos.this.getWidth() / 2f;
                        int travel = handleTravel();
                        position = travel == 0 ? 0 : clamp((event.getRawY() - origin[1]
                                - dragOffset - handleTop()) / travel);
                        StayInIos.this.requestLayout();
                    } else if (dx * dx + dy * dy > slop * slop) {
                        moved = true;
                        removeCallbacks(hold);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    removeCallbacks(hold);
                    if (dragging) {
                        prefs.edit().putBoolean(RIGHT, right).putFloat(POSITION, position).apply();
                    } else if (!cancelled) {
                        float inward = (right ? -1 : 1) * (event.getRawX() - downX);
                        float vertical = Math.abs(event.getRawY() - downY);
                        if ((moved && inward >= ui.dp(24) && inward > vertical) || (!moved && !dimAtDown))
                            performClick();
                    }
                    dragging = false;
                    touching = false;
                    wake();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    cancelGesture();
                    wake();
                    return true;
                default:
                    return true;
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            float x = right ? getWidth() - ui.dp(7) : ui.dp(7);
            float y = getHeight() / 2f;
            paint.setColor(ui.bg);
            canvas.drawRoundRect(x - ui.dp(3), y - ui.dp(25), x + ui.dp(3), y + ui.dp(25), ui.dp(3), ui.dp(3), paint);
            paint.setColor(ui.textPrimary);
            canvas.drawRoundRect(x - ui.dp(2), y - ui.dp(24), x + ui.dp(2), y + ui.dp(24), ui.dp(2), ui.dp(2), paint);
        }

        @android.annotation.TargetApi(29)
        void updateExclusion() {
            setSystemGestureExclusionRects(getVisibility() == VISIBLE
                    ? Collections.singletonList(new Rect(0, 0, getWidth(), getHeight()))
                    : Collections.emptyList());
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, activity.getString(R.string.session_move_down)));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, activity.getString(R.string.session_move_up)));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    R.id.session_move_side, activity.getString(R.string.session_move_side)));
        }

        @Override public boolean performAccessibilityAction(int action, Bundle args) {
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) position = clamp(position + 0.1f);
            else if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) position = clamp(position - 0.1f);
            else if (action == R.id.session_move_side) right = !right;
            else return super.performAccessibilityAction(action, args);
            prefs.edit().putBoolean(RIGHT, right).putFloat(POSITION, position).apply();
            StayInIos.this.requestLayout();
            wake();
            return true;
        }

        @Override protected void onFocusChanged(boolean gain, int direction, Rect previous) {
            super.onFocusChanged(gain, direction, previous);
            wake();
        }
    }
}
