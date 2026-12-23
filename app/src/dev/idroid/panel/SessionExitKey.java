// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Optional long Volume Down exit; ordinary volume events keep their existing path. */
abstract class SessionExitKey implements Runnable {
    static final long HOLD_MS = 3000;
    private boolean down, up, fired, armed;

    abstract void delay(boolean start);
    abstract void exit();

    boolean handle(boolean volumeUp, boolean pressed, boolean cancelled) {
        if (volumeUp) {
            up = pressed;
            if (pressed) {
                armed = false;
                delay(false);  // Both buttons belong to the existing screenshot chord.
            }
            return false;
        }
        if (cancelled) {
            boolean consumed = fired;
            cancel();
            return consumed;
        }
        if (pressed) {
            if (!down) {
                down = true;
                fired = false;
                if (!up) {
                    armed = true;
                    delay(true);
                }
            }
            return fired;
        }
        boolean consumed = fired;
        down = fired = armed = false;
        delay(false);
        return consumed;
    }

    @Override public void run() {
        if (!armed || !down || up || fired) return;
        armed = false;
        fired = true;
        exit();
    }

    void cancel() {
        delay(false);
        down = up = fired = armed = false;
    }
}
