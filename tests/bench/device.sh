#!/usr/bin/env bash
# The whole bench on the connected device or emulator, from nothing: install, prepare, pair, and every test.
# El banco entero en el aparato o emulador conectado, desde cero: instalar, preparar, emparejar y todas las pruebas.
#   LINK=<mc://…> SRV=<host:port of the server> device.sh <apk>
set -uo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); P=io.github.nebur692.meshagent; BAD=0
export SRV NODE_TLS_REJECT_UNAUTHORIZED=0
sh_() { adb shell "$@" 2>&1 | tr -d '\r'; }
API=$(sh_ getprop ro.build.version.sdk); echo "== Android $(sh_ getprop ro.build.version.release) (API $API)"
adb install -r "$1" | tail -1
grant() { sh_ pm grant $P "android.permission.$1" >/dev/null; }
grant POST_NOTIFICATIONS; grant READ_EXTERNAL_STORAGE; grant WRITE_EXTERNAL_STORAGE; grant ACCESS_LOCAL_NETWORK
sh_ appops set $P MANAGE_EXTERNAL_STORAGE allow >/dev/null; sh_ appops set $P SYSTEM_ALERT_WINDOW allow >/dev/null
sh_ dumpsys deviceidle whitelist +$P >/dev/null
# Up to Android 10 there are no accessibility screenshots. / Hasta Android 10 no hay capturas por accesibilidad.
[ "$API" -lt 30 ] && sh_ appops set $P PROJECT_MEDIA allow >/dev/null
printf "am start -a android.intent.action.VIEW -d '%s' %s\n" "$LINK" $P | adb shell >/dev/null; sleep 8
tap() { # by its text / por su texto
  sh_ uiautomator dump /data/local/tmp/u.xml >/dev/null
  local b; b=$(sh_ cat /data/local/tmp/u.xml | grep -o "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | tail -1 | grep -o 'bounds=.*' | grep -o '[0-9]\+' | tr '\n' ' ')
  [ -z "$b" ] && { echo "not on screen: $1"; sh_ cat /data/local/tmp/u.xml | grep -o 'text="[^"]\+"' | tr '\n' ' '; echo; return 1; }
  set -- $b; sh_ input swipe $(( ($1+$3)/2 )) $(( ($2+$4)/2 )) $(( ($1+$3)/2 )) $(( ($2+$4)/2 )) 120
}
tap Connect || { sleep 15; tap Connect; } || BAD=1
sleep 3
sh_ settings put secure enabled_accessibility_services $P/com.meshcentral.agent.MeshInputAccessibilityService; sh_ settings put secure accessibility_enabled 1
sleep 6
t() { echo "-- $*"; timeout 120 node "$HERE/$1" "${@:2}" 2>&1 | grep -v -i warn; [ "${PIPESTATUS[0]}" = 0 ] || { echo "FAILED: $*"; BAD=1; }; }
t actions.mjs; t files.mjs; t actions.mjs rights; ANSWER=no t actions.mjs consent
sh_ input keyevent 3; SECS=15 t desktop.mjs
[ "$API" -ge 28 ] && { t actions.mjs lock; sleep 2; sh_ dumpsys power | grep -q 'mWakefulness=Awake' && { echo "FAILED: still awake"; BAD=1; }; SECS=12 t desktop.mjs; }
echo "-- after a restart, untouched"; adb reboot; sleep 20; adb wait-for-device; for _ in $(seq 90); do [ "$(sh_ getprop sys.boot_completed)" = 1 ] && break; sleep 2; done; sleep 40
SECS=12 t desktop.mjs
adb logcat -d -b crash | grep -A12 "$P" | head -40 | tee /tmp/crash.txt; [ -s /tmp/crash.txt ] && BAD=1
[ $BAD = 0 ] && echo "== ALL GOOD" || echo "== SOMETHING FAILED"; exit $BAD
