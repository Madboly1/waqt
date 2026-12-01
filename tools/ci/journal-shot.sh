#!/usr/bin/env bash
# Captures a clean screenshot of Waqt's journal screen from the test build
# that is already on the branch. It builds nothing; it only installs and
# drives the app so a design picture can be drawn over the real screen.

PKG=com.example.glassproductivity
APK="$GITHUB_WORKSPACE/dist/waqt-bo2ga-notes-test.apk"
OUT="$RUNNER_TEMP/proof"
mkdir -p "$OUT"
: > "$OUT/journal-report.txt"
note() { echo "$*" | tee -a "$OUT/journal-report.txt"; }

tap_text() {
  want="$1"
  tag="$2"
  adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1 || true
  adb pull /data/local/tmp/ui.xml "$OUT/jui-$tag.xml" >/dev/null 2>&1 || true
  python3 - "$OUT/jui-$tag.xml" "$want" > "$OUT/jtap-$tag.txt" 2>/dev/null <<'PY' || true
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
    sys.exit(1)
print(point[0], point[1])
PY
  if [ -s "$OUT/jtap-$tag.txt" ]; then
    read -r X Y < "$OUT/jtap-$tag.txt"
    note "tap '$want' at $X,$Y"
    adb shell input tap "$X" "$Y"
    return 0
  fi
  note "not on screen: '$want'"
  return 1
}

adb root >/dev/null 2>&1 || true
adb wait-for-device
adb shell wm dismiss-keyguard >/dev/null 2>&1 || true

adb install -r "$APK" > "$OUT/journal-install.txt" 2>&1
note "install: $(tail -1 "$OUT/journal-install.txt")"
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
sleep 10

# The first-run tour covers the app; step through it.
for i in 1 2 3 4 5 6 7 8 9 10; do
  if tap_text "تخطي" "skip$i"; then sleep 3; break; fi
  if tap_text "يلا نبدأ" "start$i"; then sleep 4; break; fi
  if tap_text "التالي" "next$i"; then sleep 3; continue; fi
  break
done
sleep 5
tap_text "تخطي" "skip-final" || true
sleep 2
adb exec-out screencap -p > "$OUT/journal-home.png" 2>/dev/null || true

tap_text "مدونتي" journal || true
sleep 5
adb exec-out screencap -p > "$OUT/journal-screen.png" 2>/dev/null || true
note "journal shot bytes: $(stat -c %s "$OUT/journal-screen.png" 2>/dev/null || echo 0)"
note "done"
exit 0
