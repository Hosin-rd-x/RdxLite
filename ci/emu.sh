#!/bin/bash
# Runs inside the Android emulator job. Fails only if the native self-test fails
# or the app crashes; the live connect test is reported, not fatal.
set -u
APK=${1:-$(ls out-test/*.apk | head -1)}
PKG=${2:-com.rdx.lite}
P=${3:-v131}
echo "##### $PKG ($APK) shots $P-*"
mkdir -p shots
adb install -r "$APK" || exit 1
tap_text() { # tap: exact content-desc first, then first node whose text contains $1; returns 1 if not found
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  xy=$(python3 - "$1" <<'P'
import sys,re,xml.etree.ElementTree as ET
t=sys.argv[1]
try: root=ET.parse('/tmp/ui.xml').getroot()
except Exception: sys.exit(0)
nodes=list(root.iter('node'))
hit=[n for n in nodes if (n.get('content-desc') or '')==t] or [n for n in nodes if t in (n.get('text') or '')]
if hit:
    a,b,c,d=map(int,re.findall(r'\d+',hit[0].get('bounds')));print((a+c)//2,(b+d)//2)
P
)
  [ -z "$xy" ] && return 1
  adb shell input tap $xy; return 0
}
ui_has() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1; grep -q "$1" /tmp/ui.xml; }

echo "=== native self-test"
adb logcat -c
adb shell am start -W -n $PKG/com.rdx.lite.SelfTest
for i in $(seq 1 120); do sleep 2; adb logcat -d -s RDXSELFTEST:I > /tmp/self.txt; grep -q "RDXSELFTEST: \(PASS\|FAIL\)" /tmp/self.txt && break; done
cat /tmp/self.txt
echo "=== per-protocol ping from the emulator (Ping.measure, RDX VPN's method)"
adb logcat -d -s RDXPING:I | tail -30
grep -q "RDXSELFTEST: PASS" /tmp/self.txt || { echo "SELFTEST FAILED"; adb logcat -d | grep -iE "rdx|hev|UnsatisfiedLink|FATAL" | tail -40; exit 1; }

SZ=$(adb shell wm size | grep -o "[0-9]*x[0-9]*" | tail -1); W=${SZ%x*}; H=${SZ#*x}
echo "screen ${W}x${H} density $(adb shell wm density | tr -d '\r' | tail -1)"
swipe_up() { adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 400; }
echo "=== launcher icon"
adb shell input keyevent 3; sleep 2
adb shell input keyevent 284; sleep 3   # KEYCODE_ALL_APPS opens the app drawer
ui_has "VPN" || { adb shell input swipe $((W/2)) $((H*9/10)) $((W/2)) $((H/5)) 300; sleep 3; }
adb exec-out screencap -p > shots/$P-0-launcher.png
adb shell input keyevent 3; sleep 1

echo "=== UI smoke"
adb logcat -c
adb shell am start -W -n $PKG/com.rdx.lite.MainActivity
sleep 15
adb exec-out screencap -p > shots/$P-1-home.png
adb shell pidof $PKG || { echo "APP NOT RUNNING"; adb logcat -d | grep -A20 "FATAL EXCEPTION" | head -60; exit 1; }
died() { adb shell pidof $PKG >/dev/null || { echo "APP DIED $1"; adb logcat -d | grep -A30 "FATAL EXCEPTION" | head -80; exit 1; }; }
tap_text "سرورها" && sleep 3 || echo "servers tab not found"
adb exec-out screencap -p > shots/$P-2-servers.png
died "on servers tab"
if tap_text "افزودن سرور"; then sleep 2; adb exec-out screencap -p > shots/$P-3-add.png; tap_text "لغو" || adb shell input keyevent 4; sleep 1; else echo "add button not found"; fi
died "after add"
if tap_text "تست تأخیر"; then sleep 15; adb exec-out screencap -p > shots/$P-4-ping.png; else echo "ping button not found"; fi
died "after ping"
if tap_text "باز کردن"; then sleep 2; adb exec-out screencap -p > shots/$P-5-group.png; else echo "no collapsible group"; fi
swipe_up; sleep 2
adb exec-out screencap -p > shots/$P-6-group-scrolled.png
swipe_up; sleep 2
adb exec-out screencap -p > shots/$P-6b-group-scrolled.png
died "after expand"
ui_has 'ms' || true; python3 - <<'P'
import re
x=open('/tmp/ui.xml',encoding='utf-8').read()
print("ping labels on screen:", re.findall(r'text="([^"]*ms[^"]*)"', x)[:12])
P
tap_text "خانه" && sleep 2 || echo "home tab not found"
adb exec-out screencap -p > shots/$P-7-home-pinged.png

echo "=== live connect (informational)"
CONNECTED=no
if tap_text "اتصال"; then
  sleep 1
  adb exec-out screencap -p > shots/$P-7b-tap.png
  sleep 2
  tap_text "OK" || tap_text "تأیید" || true
  for i in $(seq 1 20); do sleep 2; if ui_has "content-desc=\"قطع اتصال\""; then CONNECTED=yes; break; fi; done
  sleep 12
  adb exec-out screencap -p > shots/$P-8-connected.png
fi
echo "CONNECTED=$CONNECTED"
adb logcat -d -s RDXTIME:I | tail -10
if [ "$CONNECTED" = yes ]; then
  R=$(adb shell "printf 'GET /generate_204 HTTP/1.1\r\nHost: www.gstatic.com\r\nConnection: close\r\n\r\n' | toybox nc -w 10 www.gstatic.com 80" 2>&1 | head -1)
  echo "HTTP through VPN: $R"
  adb shell dumpsys connectivity | grep -iE "VPN|tun0" | head -5
  sleep 2
  adb exec-out screencap -p > shots/$P-9-traffic.png
  if tap_text "قطع اتصال"; then sleep 4; ui_has "content-desc=\"اتصال\"" && echo "DISCONNECT=ok" || echo "DISCONNECT=not idle"; adb exec-out screencap -p > shots/$P-10-after-stop.png; fi
  adb logcat -d -s RDXTIME:I | tail -4
fi
echo "=== short screen (<700dp)"
adb shell wm size ${W}x$((H*3/4)); sleep 4
adb exec-out screencap -p > shots/$P-11-short.png
adb shell wm size reset; sleep 2
adb logcat -d | grep -A20 "FATAL EXCEPTION" | head -40
adb shell pidof $PKG >/dev/null || { echo "APP DIED"; exit 1; }
echo "EMU DONE"
