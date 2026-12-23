// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

public final class SessionExitKeyTest {
    private static int checks;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    private static final class Key extends SessionExitKey {
        boolean scheduled;
        int exits;
        @Override void delay(boolean start) { scheduled = start; }
        @Override void exit() { exits++; }
    }

    public static void main(String[] args) {
        Key key = new Key();
        check(SessionExitKey.HOLD_MS == 3000, "Exit requires a deliberate three-second hold");
        check(!key.handle(false, true, false), "Initial Down still reaches the normal volume handler");
        check(key.scheduled, "A single Volume Down starts the hold timer");
        check(!key.handle(false, false, false), "A short release still reaches the volume handler");
        check(!key.scheduled && key.exits == 0, "Short presses cancel the exit");
        key.run();
        check(key.exits == 0, "A stale timer after release cannot exit");

        key.handle(false, true, false);
        key.handle(false, true, false);
        key.run();
        check(key.exits == 1, "Holding Volume Down requests one exit");
        key.run();
        check(key.exits == 1, "Key repeats and duplicate callbacks do not trigger multiple exits");
        check(key.handle(false, true, false), "Repeats after exit cannot send another held guest key");
        check(key.handle(false, false, false), "The final release is drained after cancelling guest volume");

        key.handle(true, true, false);
        key.handle(false, true, false);
        check(!key.scheduled, "Volume Up then Down remains the screenshot chord");
        key.run();
        check(key.exits == 1, "The screenshot chord never exits");
        key.handle(true, false, false);
        key.run();
        check(key.exits == 1, "Releasing one chord button does not arm a delayed exit");
        key.handle(false, false, false);

        key.handle(false, true, false);
        key.handle(true, true, false);
        check(!key.scheduled, "Volume Down then Up also cancels the hold timer");
        key.handle(true, false, false);
        key.run();
        check(key.exits == 1, "A cancelled chord timer cannot fire after Up is released");
        key.handle(false, false, false);

        key.handle(false, true, false);
        key.cancel();
        key.run();
        check(!key.scheduled && key.exits == 1, "Focus loss, pause or disabling cancels an armed exit");
        check(!key.handle(false, false, false), "Release after cancellation follows ordinary key handling");
        key.handle(false, true, false);
        key.handle(false, false, true);
        key.run();
        check(key.exits == 1, "A cancelled key event cannot trigger an exit");

        key.handle(false, true, false);
        key.run();
        check(key.exits == 2, "A fresh hold can retry an unsuccessful exit");
        key.handle(false, false, false);
        check(!key.handle(true, true, false), "Ordinary Volume Up still reaches its normal handler");
        check(!key.scheduled, "Volume Up alone does not start an exit timer");
        key.handle(true, false, false);
        System.out.println("Session exit key: " + checks + " checks passed");
    }
}
