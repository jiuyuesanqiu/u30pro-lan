#!/system/bin/sh
set -eu
cd /data/adb/u30-lan
[ -f enabled ] || exit 0
[ "$(getprop ro.product.model)" = MU5358 ] || exit 1
for attempt in $(seq 1 90); do
    if [ "$(getprop sys.boot_completed)" = 1 ] && ip -4 addr show br0 | grep -q '192.168.0.1/24'; then
        exec sh ./start.sh
    fi
    sleep 2
done
exit 1
