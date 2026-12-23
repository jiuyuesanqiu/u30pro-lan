#!/system/bin/sh
# Run on the target with root. Read-only; do not print subscriber data.
set -eu
if [ "$(getprop ro.product.model)" != MU5358 ]; then echo "unsupported model"; exit 1; fi
printf 'Android: '; getprop ro.build.version.release
printf 'SIM state: '; getprop gsm.sim.state
printf 'SIM operator numeric: '; getprop gsm.sim.operator.numeric
printf 'Default voice subscription: '; settings get global multi_sim_voice_call
printf 'LAN interface:\n'; ip -4 addr show dev br0
[ -x /data/adb/magisk/busybox ] || { echo "Magisk busybox unavailable"; exit 1; }
echo "Read-only preflight complete. Verify IMS registration and line separately."
