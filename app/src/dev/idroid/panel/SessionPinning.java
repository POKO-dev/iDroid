// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Tracks one session separately from the saved preference and Android's confirmation UI. */
final class SessionPinning {
    // ActivityManager's lock task states. Kept numeric so this model needs no Android runtime.
    static final int NONE = 0, LOCKED = 1, PINNED = 2;
    static final long SETTLE_MS = 1000;
    enum Change { NONE, CONFIRMED, UNPINNED, DECLINED, EXIT_FAILED }

    boolean attempted, pending, ending, ownsPin, pinned, released, exitRequested;
    long requestAt;
    private long focusedAt = -1;

    int snapshot() {
        return (attempted ? 1 : 0) | (pending ? 2 : 0) | (ending ? 4 : 0)
                | (ownsPin ? 8 : 0) | (pinned ? 16 : 0) | (released ? 32 : 0)
                | (exitRequested ? 64 : 0);
    }

    void restore(int state, long requested) {
        attempted = (state & 1) != 0;
        pending = (state & 2) != 0;
        ending = (state & 4) != 0;
        ownsPin = (state & 8) != 0;
        pinned = (state & 16) != 0;
        released = (state & 32) != 0;
        exitRequested = (state & 64) != 0;
        requestAt = requested;
        focusedAt = -1;
    }

    void reset() {
        attempted = pending = ending = ownsPin = pinned = released = exitRequested = false;
        requestAt = 0;
        focusedAt = -1;
    }

    void request(long now) {
        attempted = pending = true;
        ending = false;
        released = false;
        exitRequested = false;
        requestAt = now;
        focusedAt = now;
    }

    void focusChanged(boolean focused, long now) {
        if (!focused) focusedAt = -1;
        else if (focusedAt < 0) focusedAt = now;
    }

    void release() {
        attempted = released = exitRequested = true;
        pending = ending = pinned = ownsPin = false;
    }

    void beginRelease(long now) {
        attempted = ending = exitRequested = true;
        released = false;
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
                ending = false;
                return Change.EXIT_FAILED;
            }
            return Change.NONE;
        }
        if (pinned && (pending || !wasPinned)) {
            // A vendor may publish pinning even after the confirmation timed out.
            // A stale local flag must never make the native exit unreachable.
            ownsPin = attempted && state == PINNED;
            pending = false;
            released = false;
            return Change.CONFIRMED;
        }
        if (wasPinned && !pinned) {
            release();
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
