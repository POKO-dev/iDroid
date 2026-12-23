// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Tracks one session separately from the saved preference and Android's confirmation UI. */
final class SessionPinning {
    // ActivityManager's lock task states. Kept numeric so this model needs no Android runtime.
    static final int NONE = 0, LOCKED = 1, PINNED = 2;
    static final long SETTLE_MS = 1000;
    enum Change { NONE, CONFIRMED, UNPINNED, DECLINED, EXIT_FAILED }

    boolean attempted, pending, ending, ownsPin, pinned, released;
    long requestAt;
    private long focusedAt = -1;

    void reset() {
        attempted = pending = ending = ownsPin = pinned = released = false;
        requestAt = 0;
        focusedAt = -1;
    }

    void request(long now) {
        attempted = pending = true;
        ending = false;
        released = false;
        requestAt = now;
        focusedAt = now;
    }

    void focusChanged(boolean focused, long now) {
        if (!focused) focusedAt = -1;
        else if (focusedAt < 0) focusedAt = now;
    }

    void release() {
        attempted = released = true;
        pending = ending = pinned = ownsPin = false;
    }

    void beginRelease(long now) {
        attempted = released = ending = true;
        pending = false;
        requestAt = now;
    }

    Change observe(int state, boolean focused, long now) {
        focusChanged(focused, now);
        boolean wasPinned = pinned;
        pinned = state != NONE;
        if (ending) {
            if (!pinned) {
                release();
                return Change.UNPINNED;
            }
            if (focused && now - requestAt >= 3 * SETTLE_MS) {
                ending = released = false;
                return Change.EXIT_FAILED;
            }
            return Change.NONE;
        }
        if (pending && pinned) {
            ownsPin = state == PINNED;
            pending = false;
            return Change.CONFIRMED;
        }
        if (wasPinned && !pinned) {
            ownsPin = pending = false;
            released = true;
            return Change.UNPINNED;
        }
        // Pinning starts asynchronously. Time spent reading Android's prompt is not
        // time for its accepted state to settle after the app regains focus.
        if (pending && focused && now - focusedAt >= SETTLE_MS) {
            pending = false;
            released = true;
            return Change.DECLINED;
        }
        return Change.NONE;
    }
}
