// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Run with scripts/test-panel.sh; no device or firmware is needed. */
public final class SessionPinningTest {
    private static int checks;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    public static void main(String[] args) {
        SessionPinning pin = new SessionPinning();
        check(!pin.attempted && !pin.pinned && !pin.released, "A new session may request pinning");

        pin.request(100);
        check(pin.observe(SessionPinning.NONE, true, 101) == SessionPinning.Change.NONE,
                "A request must not be treated as declined immediately");
        check(pin.pending && !pin.pinned, "Asking Android does not mean pinning succeeded");
        check(pin.observe(SessionPinning.NONE, false, 10000) == SessionPinning.Change.NONE,
                "Do not time out while Android's confirmation has focus");
        check(pin.pending, "A user can take their time reading the confirmation");
        check(pin.observe(SessionPinning.PINNED, true, 10001) == SessionPinning.Change.CONFIRMED,
                "Android confirms the request");
        check(pin.ownsPin && pin.pinned && !pin.pending, "Only confirmed pinning is active and owned");

        check(pin.observe(SessionPinning.NONE, true, 11000) == SessionPinning.Change.UNPINNED,
                "Notice when the user unpins through Android");
        check(pin.released && pin.attempted && !pin.ownsPin,
                "Do not pin again after a deliberate system exit");

        pin.request(12000);
        check(pin.observe(SessionPinning.NONE, true, 13000) == SessionPinning.Change.DECLINED,
                "A declined or unsupported request leaves protection off");
        check(pin.released && !pin.pending && pin.attempted, "Do not keep asking after a decline");
        check(pin.observe(SessionPinning.NONE, true, 14000) == SessionPinning.Change.NONE,
                "Report a decline only once");

        pin.request(15000);
        pin.observe(SessionPinning.PINNED, true, 16000);
        pin.beginRelease(16000);
        check(pin.observe(SessionPinning.PINNED, true, 16001) == SessionPinning.Change.NONE,
                "Allow Android time to finish an accepted stop request");
        check(pin.ending && pin.ownsPin, "Keep ownership until Android confirms the exit");
        check(pin.observe(SessionPinning.NONE, true, 16500) == SessionPinning.Change.UNPINNED,
                "Finish the exit when Android is no longer pinned");
        check(pin.released && !pin.pinned && !pin.ownsPin && !pin.pending,
                "Showing Android controls ends the session's protection");
        pin.observe(SessionPinning.NONE, true, 17000);
        check(pin.released && pin.attempted, "Later focus changes do not rearm a released session");

        pin.request(17000);
        pin.observe(SessionPinning.PINNED, true, 17001);
        pin.beginRelease(17100);
        check(pin.observe(SessionPinning.PINNED, true, 20100) == SessionPinning.Change.EXIT_FAILED,
                "Report a stop request that Android did not complete");
        check(pin.ownsPin && pin.pinned && !pin.ending && !pin.released,
                "An unsuccessful stop must remain retryable and must not claim protection is off");

        pin.reset();
        pin.observe(SessionPinning.PINNED, true, 18000);
        check(pin.pinned && !pin.ownsPin, "A pre-existing pin is not owned by this activity");
        pin.reset();
        pin.request(19000);
        pin.observe(SessionPinning.LOCKED, true, 20000);
        check(pin.pinned && !pin.ownsPin, "Never claim ownership of administrator lock task mode");
        pin.reset();
        check(!pin.attempted && !pin.pending && !pin.ownsPin && !pin.pinned && !pin.released,
                "Turning the preference back on starts a fresh session");

        pin.request(100);
        pin.observe(SessionPinning.NONE, false, 10000);
        check(pin.observe(SessionPinning.NONE, true, 10001) == SessionPinning.Change.NONE,
                "Returning from the confirmation must allow time for Android to publish its state");
        check(pin.pending && !pin.released, "Keep a delayed confirmation pending after focus returns");
        check(pin.observe(SessionPinning.PINNED, true, 10100) == SessionPinning.Change.CONFIRMED,
                "Recognize pinning that starts just after the confirmation closes");
        check(pin.ownsPin && !pin.released, "A delayed confirmation must still allow the app to unpin");

        pin.reset();
        pin.request(20000);
        pin.focusChanged(false, 20001);
        pin.focusChanged(true, 23000);
        check(pin.observe(SessionPinning.NONE, true, 23000) == SessionPinning.Change.NONE,
                "Focus callbacks must catch a prompt that opens and closes between polls");
        check(pin.pending, "Brief prompts still get the full settle interval");
        check(pin.observe(SessionPinning.NONE, true, 24000) == SessionPinning.Change.DECLINED,
                "A cancelled prompt is still recognized after the settle interval");
        check(pin.released && pin.attempted && !pin.ownsPin,
                "A cancelled prompt must not repin or claim ownership");
        pin.reset();
        pin.request(100);
        pin.observe(SessionPinning.NONE, true, 1100);
        check(pin.released, "A cancelled confirmation leaves navigation available");
        check(pin.observe(SessionPinning.PINNED, true, 5000) == SessionPinning.Change.CONFIRMED,
                "A very late native pin is still recognized after the timeout");
        check(pin.pinned && !pin.released, "Never report protection off while Android remains pinned");
        pin.beginRelease(5001);
        check(pin.exitRequested && !pin.released, "Requesting exit does not claim native exit succeeded");
        check(pin.observe(SessionPinning.PINNED, true, 8001) == SessionPinning.Change.EXIT_FAILED,
                "A stalled native exit offers a retry");
        check(pin.exitRequested && !pin.ending && !pin.released,
                "An exit timeout keeps Android bars available without claiming success");
        pin.beginRelease(8100);
        check(pin.observe(SessionPinning.NONE, true, 8200) == SessionPinning.Change.UNPINNED,
                "Retry can complete a previously failed native exit");
        check(pin.exitRequested && pin.released && pin.attempted,
                "A completed retry cannot silently request pinning again");

        pin.request(9000);
        pin.observe(SessionPinning.PINNED, true, 9001);
        SessionPinning restored = new SessionPinning();
        restored.restore(pin.snapshot(), pin.requestAt);
        check(restored.pinned && restored.ownsPin && restored.attempted,
                "A recreated activity remembers its active session");
        check(restored.requestAt == 9000, "Restoration retains the original request time");
        restored.beginRelease(9100);
        pin.restore(restored.snapshot(), restored.requestAt);
        check(pin.ending && pin.exitRequested && !pin.released,
                "Recreation during native exit keeps the pending exit reachable");
        pin.observe(SessionPinning.NONE, true, 9200);
        restored.restore(pin.snapshot(), pin.requestAt);
        check(restored.released && restored.exitRequested && !restored.pending,
                "Recreation after exit does not arm another confirmation");
        check(restored.observe(SessionPinning.NONE, true, 15000) == SessionPinning.Change.NONE,
                "A restored exit stays finished when focus returns");

        pin.reset();
        pin.request(100);
        restored.restore(pin.snapshot(), pin.requestAt);
        check(restored.observe(SessionPinning.NONE, true, 10000) == SessionPinning.Change.NONE,
                "Restored confirmation gets a fresh focus settle interval");
        check(restored.observe(SessionPinning.PINNED, true, 10001) == SessionPinning.Change.CONFIRMED,
                "A restored pending confirmation can still succeed");
        restored.observe(SessionPinning.NONE, true, 11000);
        check(restored.released && restored.exitRequested, "A native unpin also restores Android navigation");
        System.out.println("Session pinning: " + checks + " checks passed");
    }
}
