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

# Capture only stable, visible screens from the freshly installed emulator.
# This never taps a VPN connection, edits a profile, or changes a settings control.
assert_visible_title() {
  local xml="$1"
  local titles="$2"
  local require_settings_back="${3:-false}"
  python3 - "$xml" "$titles" "$require_settings_back" <<'PY'
import re, sys, xml.etree.ElementTree as ET
normalize = lambda value: re.sub(r'[\u200c\u200d\u0640]', '', value)
root = ET.parse(sys.argv[1]).getroot()
visible = {normalize(node.get('text', '')) for node in root.iter('node')}
visible |= {normalize(node.get('content-desc', '')) for node in root.iter('node')}
expected = {normalize(title) for title in sys.argv[2].split('|')}
assert visible.intersection(expected), f'Expected visible title from {expected}; found {visible}'
assert not any(node.get('resource-id') == 'com.rezavpn:id/alertTitle' for node in root.iter('node')), 'Unexpected dialog'
if sys.argv[3] == 'true':
    back = {normalize('بازگشت به تنظیمات'), normalize('Back to settings')}
    assert visible.intersection(back), 'Settings category back control is missing'
PY
}

capture_verified_screen() {
  local basename="$1"
  local titles="$2"
  local require_settings_back="${3:-false}"
  local attempt
  for attempt in $(seq 1 15); do
    dump_ui_to "screenshots/${basename}.xml" || continue
    if assert_visible_title "screenshots/${basename}.xml" "$titles" "$require_settings_back"; then break; fi
    sleep 1
  done
  assert_visible_title "screenshots/${basename}.xml" "$titles" "$require_settings_back"
  adb exec-out screencap -p > "screenshots/${basename}.png"
  test -s "screenshots/${basename}.png"
}

# Verify and capture every primary tab before entering settings subpages.
tap_visible_label '^(ویپیان|VPN)$' content-desc
for attempt in $(seq 1 15); do
  sleep 1
  dump_ui
  if assert_tab_selected screenshots/window.xml 'VPN' || assert_tab_selected screenshots/window.xml 'وی‌پی‌ان'; then break; fi
done
assert_visible_title screenshots/window.xml 'RezVpN'
capture_verified_screen home-page 'RezVpN'

tap_visible_label '^پروفایلها$' content-desc
for attempt in $(seq 1 15); do
  sleep 1
  dump_ui
  if assert_tab_selected screenshots/window.xml 'پروفایل‌ها'; then break; fi
done
assert_tab_selected screenshots/window.xml 'پروفایل‌ها'
capture_verified_screen profiles-page 'پروفایل‌ها|Profiles'

# Capture the redesigned settings landing page only after its selected tab and
# visible App preferences category are verified in the live accessibility tree.
tap_visible_label '^(تنظیمات|Settings)$' content-desc
for attempt in $(seq 1 15); do
  sleep 1
  dump_ui_to screenshots/advanced-settings-window.xml || continue
  if assert_advanced_settings_screen screenshots/advanced-settings-window.xml; then break; fi
done
assert_advanced_settings_screen screenshots/advanced-settings-window.xml
capture_verified_screen advanced-settings-page 'تنظیمات|Settings'

capture_settings_category() {
  local accessible_pattern="$1"
  local title="$2"
  local basename="$3"
  tap_visible_label "$accessible_pattern" content-desc
  capture_verified_screen "$basename" "$title" true
  tap_visible_label '^(بازگشت به تنظیمات|Back to settings)$' content-desc
  for attempt in $(seq 1 15); do
    sleep 1
    dump_ui_to screenshots/advanced-settings-window.xml || continue
    if assert_advanced_settings_screen screenshots/advanced-settings-window.xml; then break; fi
  done
  assert_advanced_settings_screen screenshots/advanced-settings-window.xml
}

# Visit each settings category, verify its actual page title and back control,
# take a screenshot, and return without touching any setting.
capture_settings_category '^تنظیمات برنامه$' 'تنظیمات برنامه' app-preferences-page
capture_settings_category '^آزمایش$' 'آزمایش' testing-settings-page
capture_settings_category '^اتصالها$' 'اتصال‌ها' connection-settings-page
capture_settings_category '^.*FilterNet.*$' 'عیب‌یابی هوشمند شبکه (FilterNet)' filternet-settings-page
capture_settings_category '^زنجیرهٔ اتصال$' 'زنجیرهٔ اتصال' connection-chain-settings-page
capture_settings_category '^تقسیم تونل$' 'تقسیم تونل' split-tunnel-settings-page
capture_settings_category '^اشتراکگذاری ویپیان$' 'اشتراک‌گذاری وی‌پی‌ان' sharing-settings-page
capture_settings_category '^محافظت سیستم$' 'محافظت سیستم' system-protection-settings-page

tap_visible_label '^(ویپیان|VPN)$' content-desc
for attempt in $(seq 1 15); do
  sleep 1
  dump_ui || continue
  if assert_tab_selected screenshots/window.xml 'VPN' || assert_tab_selected screenshots/window.xml 'وی‌پی‌ان'; then break; fi
done
assert_tab_selected screenshots/window.xml 'VPN' || assert_tab_selected screenshots/window.xml 'وی‌پی‌ان'

tap_visible_label '^پروفایلها$' content-desc
for attempt in $(seq 1 15); do
  sleep 1
  dump_ui || continue
  if assert_tab_selected screenshots/window.xml 'پروفایل‌ها'; then break; fi
done
assert_tab_selected screenshots/window.xml 'پروفایل‌ها'
tap_visible_label '^(تست|Test)$'
capture_verified_screen connection-testing-page 'آزمایش اتصال‌ها|Connection testing'
