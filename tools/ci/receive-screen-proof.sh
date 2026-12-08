#!/usr/bin/env bash
# Proof run for the Bo2ga -> Waqt handoff, executed on an Android emulator.
# Installs the published build, installs the test build over it without
# uninstalling, checks the journal entry survived, screenshots the receive
# screen, then checks cancel writes nothing and add keeps the existing entry.
# Writes its evidence to $RUNNER_TEMP/proof.

PKG=com.example.glassproductivity
NEW_APK="$GITHUB_WORKSPACE/app/build/outputs/apk/release/app-release.apk"
OLD_APK="$RUNNER_TEMP/waqt-published.apk"
OUT="$RUNNER_TEMP/proof"
RESULT="$OUT/report.txt"
mkdir -p "$OUT"
: > "$RESULT"

note() { echo "$*" | tee -a "$RESULT"; }

tap_text() {
  want="$1"
  tag="$2"
  adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1 || true
  adb pull /data/local/tmp/ui.xml "$OUT/ui-$tag.xml" >/dev/null 2>&1 || true
  python3 - "$OUT/ui-$tag.xml" "$want" > "$OUT/tap.txt" 2>"$OUT/tap-$tag.err" <<'PY' || true
import re, sys
path, want = sys.argv[1], sys.argv[2]
xml = open(path, encoding="utf-8").read()
point = None
for node in re.findall(r'<node[^>]*>', xml):
    text = re.search(r'text="([^"]*)"', node)
    if not text or want not in text.group(1):
        continue
    box = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not box:
        continue
    x1, y1, x2, y2 = map(int, box.groups())
    point = ((x1 + x2) // 2, (y1 + y2) // 2)
if point is None:
    sys.exit("no on-screen element with text: " + want)
print(point[0], point[1])
PY
  if [ -s "$OUT/tap.txt" ]; then
    read -r X Y < "$OUT/tap.txt"
    note "tap '$want' at $X,$Y"
    adb shell input tap "$X" "$Y"
  else
    note "TAP MISSED: '$want' not on screen"
  fi
}

adb root >/dev/null 2>&1 || true
adb wait-for-device
adb shell wm dismiss-keyguard >/dev/null 2>&1 || true
note "adb identity: $(adb shell id | tr -d '\r')"

adb install -r "$OLD_APK" > "$OUT/1-install-published.txt" 2>&1
note "install published build: $(tail -1 "$OUT/1-install-published.txt")"
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
sleep 6
adb shell am force-stop "$PKG" || true
sleep 1

DATEKEY=$(adb shell date +%Y-%m-%d | tr -d '\r')
note "journal date key: $DATEKEY"
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" "<map>" "    <string name=\"$DATEKEY\">تدوينة قديمة اتكتبت قبل التحديث</string>" "</map>" > "$OUT/seed-waqt_daily_journal.xml"
adb push "$OUT/seed-waqt_daily_journal.xml" /data/local/tmp/waqt_daily_journal.xml >/dev/null 2>&1 || true
adb shell "mkdir -p /data/data/$PKG/shared_prefs"
adb shell "cp /data/local/tmp/waqt_daily_journal.xml /data/data/$PKG/shared_prefs/waqt_daily_journal.xml"
adb shell "chown \$(stat -c %u /data/data/$PKG):\$(stat -c %g /data/data/$PKG) /data/data/$PKG/shared_prefs/waqt_daily_journal.xml"
adb shell "chmod 660 /data/data/$PKG/shared_prefs/waqt_daily_journal.xml"
adb shell "cat /data/data/$PKG/shared_prefs/waqt_daily_journal.xml" > "$OUT/2-journal-before-update.txt" 2>&1
note "journal before update: $(tr -d '\n' < "$OUT/2-journal-before-update.txt")"

adb install -r "$NEW_APK" > "$OUT/3-install-over.txt" 2>&1
note "install test build over it: $(tail -1 "$OUT/3-install-over.txt")"
adb shell dumpsys package "$PKG" > "$OUT/3-dumpsys.txt" 2>&1
grep -E "versionCode=|versionName=|firstInstallTime|lastUpdateTime" "$OUT/3-dumpsys.txt" | head -6 | tee -a "$RESULT"
adb shell "cat /data/data/$PKG/shared_prefs/waqt_daily_journal.xml" > "$OUT/4-journal-after-update.txt" 2>&1
if grep -q "تدوينة قديمة" "$OUT/4-journal-after-update.txt"; then
  note "PASS: journal entry survived the update"
else
  note "FAIL: journal entry lost"
fi

NOTE1="قرأت 20 صفحة من كتاب العادات الذرية"
# Mark the first-run tour as done and open the journal, so the card is seen
# landing in the day rather than over a welcome screen.
adb shell "mkdir -p /data/data/$PKG/shared_prefs"
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" "<map>" "    <boolean name=\"onboarding_done\" value=\"true\" />" "    <boolean name=\"is_arabic\" value=\"true\" />" "</map>" > "$OUT/seed-waqt_prefs.xml"
adb push "$OUT/seed-waqt_prefs.xml" /data/local/tmp/waqt_prefs.xml >/dev/null 2>&1 || true
adb shell "cp /data/local/tmp/waqt_prefs.xml /data/data/$PKG/shared_prefs/waqt_prefs.xml"
adb shell "chown \$(stat -c %u /data/data/$PKG):\$(stat -c %g /data/data/$PKG) /data/data/$PKG/shared_prefs/waqt_prefs.xml"
adb shell "chmod 660 /data/data/$PKG/shared_prefs/waqt_prefs.xml"
adb shell am force-stop "$PKG" || true
sleep 1
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
sleep 10
for i in 1 2 3; do
  if tap_text "مدونتي" "journal$i"; then sleep 4; break; fi
  sleep 2
done
# The bottom tabs are drawn icons; tap the journal tab by position as well.
adb shell input tap 178 2018 || true
sleep 4
adb exec-out screencap -p > "$OUT/5a-journal-tab.png" 2>/dev/null || true
sleep 2
adb exec-out screencap -p > "$OUT/5b-journal.png" 2>/dev/null || true
note "journal screen shot bytes: $(stat -c %s "$OUT/5b-journal.png" 2>/dev/null || echo 0)"

adb shell "am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT \"$NOTE1\" -n $PKG/.IncomingNoteActivity" > "$OUT/5-start-cancel.txt" 2>&1 || true
sleep 6
adb exec-out screencap -p > "$OUT/6-receive-screen.png" 2>/dev/null || true
note "receive screen shot bytes: $(stat -c %s "$OUT/6-receive-screen.png" 2>/dev/null || echo 0)"
tap_text "إلغاء" cancel
sleep 4
adb shell "cat /data/data/$PKG/shared_prefs/waqt_daily_journal.xml" > "$OUT/7-journal-after-cancel.txt" 2>&1
if grep -q "العادات الذرية" "$OUT/7-journal-after-cancel.txt"; then
  note "FAIL: cancel wrote the note"
else
  note "PASS: cancel wrote nothing"
fi

NOTE2="ملاحظة اختبار الإضافة"
adb shell "am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT \"$NOTE2\" -n $PKG/.IncomingNoteActivity" > "$OUT/8-start-add.txt" 2>&1 || true
sleep 6
adb exec-out screencap -p > "$OUT/9-receive-screen-add.png" 2>/dev/null || true
tap_text "أضفها للتدوينة" add
sleep 8
adb shell "cat /data/data/$PKG/shared_prefs/waqt_daily_journal.xml" > "$OUT/10-journal-after-append.txt" 2>&1
if grep -q "تدوينة قديمة" "$OUT/10-journal-after-append.txt"; then
  note "PASS: existing entry still there after add"
else
  note "FAIL: existing entry gone after add"
fi
if grep -q "ملاحظة اختبار الإضافة" "$OUT/10-journal-after-append.txt"; then
  note "PASS: new note added"
else
  note "FAIL: new note missing"
fi
adb exec-out screencap -p > "$OUT/11-journal-after-append.png" 2>/dev/null || true
adb shell dumpsys activity activities > "$OUT/12-activities.txt" 2>&1 || true

note "done"
exit 0
