#!/system/bin/sh
set -eu
cd /data/adb/u30-lan
[ -f enabled ] || exit 0
[ "$(getprop ro.product.model)" = MU5358 ] && [ "$(getprop ro.build.version.sdk)" = 35 ] || exit 1
for attempt in $(seq 1 90); do
    [ -f enabled ] || exit 0
    if [ "$(getprop sys.boot_completed)" = 1 ] && ip -4 addr show dev br0 | grep -q 'inet 192[.]168[.]0[.]1/24 '; then
        exec sh ./start.sh
    fi
    sleep 2
done
exit 1
