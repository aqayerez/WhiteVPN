#!/usr/bin/env bash
set -eu
mkdir -p screenshots
trap 'adb exec-out screencap -p > screenshots/failure.png 2>/dev/null || true' ERR
./gradlew -PfirebaseFreeDebug=true installDebug
adb shell am start -W -n com.rezavpn/com.whitedns.vpn.MainActivity
mkdir -p screenshots
dump_ui() {
  adb shell uiautomator dump /sdcard/window.xml >/dev/null
  adb pull /sdcard/window.xml screenshots/window.xml >/dev/null
}
sleep 5
dump_ui
# Click the checkbox and enabled acceptance button through UI only,
# within this ephemeral emulator, then verify the dialog has closed.
if grep -F 'resource-id="com.rezavpn:id/alertTitle"' screenshots/window.xml >/dev/null; then
  grep -F 'سیاست حریم خصوصی' screenshots/window.xml >/dev/null
  coords=$(python3 -c 'import sys,re,xml.etree.ElementTree as E; r=E.parse(sys.argv[1]); n=next(x for x in r.iter("node") if x.get("class")=="android.widget.CheckBox" and x.get("checked")=="false" and x.get("enabled")=="true"); a=list(map(int,re.findall(r"\d+",n.get("bounds")))); print((a[0]+a[2])//2,(a[1]+a[3])//2)' screenshots/window.xml)
  adb shell input tap $coords
  sleep 1
  dump_ui
  coords=$(python3 -c 'import sys,re,xml.etree.ElementTree as E; r=E.parse(sys.argv[1]); assert any(x.get("class")=="android.widget.CheckBox" and x.get("checked")=="true" for x in r.iter("node")); n=next(x for x in r.iter("node") if x.get("resource-id")=="android:id/button1" and x.get("enabled")=="true"); a=list(map(int,re.findall(r"\d+",n.get("bounds")))); print((a[0]+a[2])//2,(a[1]+a[3])//2)' screenshots/window.xml)
  adb shell input tap $coords
fi
for attempt in $(seq 1 20); do
  sleep 2
  dump_ui || continue
  if grep -F 'RezVpN' screenshots/window.xml >/dev/null && ! grep -F 'resource-id="com.rezavpn:id/alertTitle"' screenshots/window.xml >/dev/null; then break; fi
done
adb exec-out screencap -p > screenshots/rezvpn-emulator.png
test -s screenshots/rezvpn-emulator.png
grep -F 'RezVpN' screenshots/window.xml >/dev/null
! grep -F 'resource-id="com.rezavpn:id/alertTitle"' screenshots/window.xml >/dev/null
