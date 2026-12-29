#!/usr/bin/env bash
set -eu
mkdir -p screenshots
trap 'adb exec-out screencap -p > screenshots/failure.png 2>/dev/null || true' ERR
./gradlew -PfirebaseFreeDebug=true installDebug
adb shell am start -W -n com.rezavpn/com.whitedns.vpn.MainActivity

dump_ui_to() {
  local output="$1"
  adb shell uiautomator dump /sdcard/window.xml >/dev/null
  adb pull /sdcard/window.xml "$output" >/dev/null
}
dump_ui() {
  dump_ui_to screenshots/window.xml
}

sleep 5
dump_ui
# Handle only the app's normal privacy notice with visible UI controls. This
# never invokes Android's VPN permission prompt and never starts a VPN.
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
grep -F 'RezVpN' screenshots/window.xml >/dev/null
! grep -F 'resource-id="com.rezavpn:id/alertTitle"' screenshots/window.xml >/dev/null

# Match only the exact accessible label, climbing to its clickable tab container.
tap_visible_label() {
  local pattern="$1"
  local field="${2:-any}"
  local attempt coords
  for attempt in $(seq 1 10); do
    dump_ui
    coords=$(python3 - "$pattern" screenshots/window.xml "$field" <<'PY'
import re, sys, xml.etree.ElementTree as ET
def normalize(value):
    return re.sub(r'[\u200c\u200d\u0640]', '', value)
pattern = re.compile(normalize(sys.argv[1]))
root = ET.parse(sys.argv[2]).getroot()
parent = {id(child): node for node in root.iter('node') for child in node}
fields = ('content-desc',) if sys.argv[3] == 'content-desc' else ('text', 'content-desc')
for node in root.iter('node'):
    if not any(pattern.fullmatch(normalize(node.get(k, ''))) for k in fields):
        continue
    candidate = node
    while candidate is not None and candidate.get('clickable') != 'true':
        candidate = parent.get(id(candidate))
    if candidate is None or candidate.get('enabled') != 'true':
        continue
    bounds = re.findall(r'\d+', candidate.get('bounds', ''))
    if len(bounds) == 4:
        x1, y1, x2, y2 = map(int, bounds)
        if x2 > x1 and y2 > y1:
            print((x1+x2)//2, (y1+y2)//2)
            break
PY
)
    if [ -n "$coords" ]; then
      adb shell input tap $coords
      return 0
    fi
    adb shell input swipe 540 1400 540 560 450
    sleep 1
  done
  echo "Could not find visible UI label matching: $pattern" >&2
  return 1
}

assert_tab_selected() {
  python3 - "$1" "$2" <<'PY'
import re, sys, xml.etree.ElementTree as ET
normalize = lambda value: re.sub(r'[\u200c\u200d\u0640]', '', value)
expected = normalize(sys.argv[2])
root = ET.parse(sys.argv[1]).getroot()
assert any(normalize(node.get('content-desc', '')) == expected and node.get('selected') == 'true'
           for node in root.iter('node')), f'Expected selected tab: {sys.argv[2]}'
assert not any(node.get('resource-id') == 'com.rezavpn:id/alertTitle' for node in root.iter('node')), 'Unexpected alert/dialog'
PY
}

assert_advanced_settings_screen() {
  python3 - "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
normalize = lambda value: re.sub(r'[\u200c\u200d\u0640]', '', value)
root = ET.parse(sys.argv[1]).getroot()
settings_labels = {normalize('تنظیمات'), normalize('Settings')}
assert any(normalize(node.get('content-desc', '')) in settings_labels
           and node.get('selected') == 'true' for node in root.iter('node')), 'Settings tab is not selected'
category_labels = {normalize('App preferences'), normalize('تنظیمات برنامه')}
assert any(normalize(node.get('text', '')) in category_labels
           or normalize(node.get('content-desc', '')) in category_labels for node in root.iter('node')), \
       'App preferences category is not visible'
assert not any(node.get('resource-id') == 'com.rezavpn:id/alertTitle' for node in root.iter('node')), 'Unexpected alert/dialog'
PY
}

# Capture the redesigned settings landing page only after its selected tab and
# visible App preferences category are verified in the live accessibility tree.
tap_visible_label '^(تنظیمات|Settings)$' content-desc
for attempt in $(seq 1 15); do
  sleep 1
  dump_ui_to screenshots/advanced-settings-window.xml || continue
  if assert_advanced_settings_screen screenshots/advanced-settings-window.xml; then break; fi
done
assert_advanced_settings_screen screenshots/advanced-settings-window.xml
adb exec-out screencap -p > screenshots/advanced-settings-page.png
test -s screenshots/advanced-settings-page.png

# Return to the VPN/home tab, verifying it is active before continuing the
# existing genuine Profiles -> Test navigation below.
tap_visible_label '^(ویپیان|VPN)$' content-desc
for attempt in $(seq 1 15); do
  sleep 1
  dump_ui || continue
  if assert_tab_selected screenshots/window.xml 'VPN'; then break; fi
  if assert_tab_selected screenshots/window.xml 'وی‌پی‌ان'; then break; fi
done
if ! assert_tab_selected screenshots/window.xml 'VPN' && ! assert_tab_selected screenshots/window.xml 'وی‌پی‌ان'; then
  echo 'VPN/home tab never became selected' >&2
  exit 1
fi

# Enter the genuine Profiles screen and open its Test action. Matching is by
# visible accessibility text; the UI is scrolled only if the control is offscreen.
tap_visible_label '^پروفایل‌ها$' content-desc
# Confirm the actual bottom-nav destination changed before looking for Test.
for attempt in $(seq 1 15); do
  sleep 1
  dump_ui || continue
  if python3 - screenshots/window.xml <<'PY'
import re, sys, xml.etree.ElementTree as ET
normalize = lambda value: re.sub(r'[\u200c\u200d\u0640]', '', value)
root = ET.parse(sys.argv[1]).getroot()
if any(normalize(node.get('content-desc', '')) == normalize('پروفایل‌ها') and node.get('selected') == 'true' for node in root.iter('node')):
    raise SystemExit(0)
raise SystemExit(1)
PY
  then break; fi
done
python3 - screenshots/window.xml <<'PY'
import re, sys, xml.etree.ElementTree as ET
normalize = lambda value: re.sub(r'[\u200c\u200d\u0640]', '', value)
root = ET.parse(sys.argv[1]).getroot()
assert any(normalize(node.get('content-desc', '')) == normalize('پروفایل‌ها') and node.get('selected') == 'true' for node in root.iter('node')), 'Profiles bottom-nav tab never became selected'
PY
tap_visible_label '^(تست|Test)$'
for attempt in $(seq 1 20); do
  sleep 1
  dump_ui || continue
  if grep -E 'آزمایش اتصال‌ها|Connection testing' screenshots/window.xml >/dev/null; then break; fi
done
# Fail closed: only upload a screenshot if the redesigned real page is visible.
grep -E 'آزمایش اتصال‌ها|Connection testing' screenshots/window.xml >/dev/null
! grep -F 'resource-id="com.rezavpn:id/alertTitle"' screenshots/window.xml >/dev/null
adb exec-out screencap -p > screenshots/connection-testing-page.png
test -s screenshots/connection-testing-page.png
