#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# The panel's platform-independent checks; a JDK is enough, no Android SDK or firmware.
set -eu
cd "$(dirname "$0")/.."
task_classes="$(mktemp -d)"
trap 'rm -rf "$task_classes"' EXIT HUP INT TERM
javac --release 8 -d "$task_classes" \
  app/src/dev/idroid/panel/SessionPinning.java tests/panel/SessionPinningTest.java \
  app/src/dev/idroid/panel/SessionExitKey.java tests/panel/SessionExitKeyTest.java \
  app/src/dev/idroid/panel/BootStats.java app/src/dev/idroid/panel/PhoneDisplay.java \
  tests/android/PhoneDisplayTest.java \
  app/src/dev/idroid/panel/RimTouch.java tests/android/RimTouchTest.java
java -cp "$task_classes" dev.idroid.panel.SessionPinningTest
java -cp "$task_classes" dev.idroid.panel.SessionExitKeyTest
java -cp "$task_classes" dev.idroid.panel.PhoneDisplayTest
java -cp "$task_classes" dev.idroid.panel.RimTouchTest
