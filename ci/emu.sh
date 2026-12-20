#!/bin/bash
# Runs inside the Android emulator job. Fails only if the native self-test fails
# or the app crashes; the live connect test is reported, not fatal.
set -u
APK=$(ls out-test/*.apk | head -1)
mkdir -p shots
adb install -r "$APK" || exit 1
tap_text() { # tap first node whose text contains $1; returns 1 if not found
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  xy=$(python3 - "$1" <<'P'
import sys,re,xml.etree.ElementTree as ET
t=sys.argv[1]
try: root=ET.parse('/tmp/ui.xml').getroot()
except Exception: sys.exit(0)
for n in root.iter('node'):
    if t in (n.get('text') or ''):
        a,b,c,d=map(int,re.findall(r'\d+',n.get('bounds')));print((a+c)//2,(b+d)//2);break
P
)
  [ -z "$xy" ] && return 1
  adb shell input tap $xy; return 0
}
ui_has() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1; grep -q "$1" /tmp/ui.xml; }

echo "=== native self-test"
adb logcat -c
adb shell am start -W -n com.rdx.lite/.SelfTest
sleep 6
adb logcat -d -s RDXSELFTEST:I | tee /tmp/self.txt
grep -q "RDXSELFTEST: PASS" /tmp/self.txt || { echo "SELFTEST FAILED"; adb logcat -d | grep -iE "rdx|hev|UnsatisfiedLink|FATAL" | tail -40; exit 1; }

echo "=== UI smoke"
adb logcat -c
adb shell am start -W -n com.rdx.lite/.MainActivity
sleep 15
adb exec-out screencap -p > shots/1-main.png
adb shell pidof com.rdx.lite || { echo "APP NOT RUNNING"; adb logcat -d | grep -A20 "FATAL EXCEPTION" | head -60; exit 1; }
if tap_text "افزودن کانفیگ شخصی"; then sleep 2; adb exec-out screencap -p > shots/2-add.png; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1; else echo "add button not found"; fi

echo "=== live connect (informational)"
CONNECTED=no
if tap_text "اتصال"; then
  sleep 3
  tap_text "OK" || tap_text "تأیید" || true
  for i in $(seq 1 20); do sleep 2; if ui_has "وصل هستی"; then CONNECTED=yes; break; fi; done
  adb exec-out screencap -p > shots/3-connect.png
fi
echo "CONNECTED=$CONNECTED"
if [ "$CONNECTED" = yes ]; then
  R=$(adb shell "printf 'GET /generate_204 HTTP/1.1\r\nHost: www.gstatic.com\r\nConnection: close\r\n\r\n' | toybox nc -w 10 www.gstatic.com 80" 2>&1 | head -1)
  echo "HTTP through VPN: $R"
  adb shell dumpsys connectivity | grep -iE "VPN|tun0" | head -5
fi
adb logcat -d | grep -A20 "FATAL EXCEPTION" | head -40
adb shell pidof com.rdx.lite >/dev/null || { echo "APP DIED"; exit 1; }
echo "EMU DONE"
