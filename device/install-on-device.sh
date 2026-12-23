#!/system/bin/sh
# Manual fresh-install operation. No communication is initiated.
set -eu
umask 077
[ "${1:-}" = "--confirm-fresh-install" ] || { echo "Run from the staged directory with --confirm-fresh-install"; exit 2; }
[ "$(id -u)" = 0 ] && [ "$(getprop ro.product.model)" = MU5358 ] || exit 1
[ ! -e /data/adb/u30-lan ] || { echo "Existing install: use documented upgrade procedure"; exit 1; }
[ ! -e /data/adb/modules/u30voicecapable ] && [ ! -e /data/adb/modules/u30lanvoicecapable ] || {
    echo "Existing voice overlay: do not overwrite it"; exit 1;
}
[ "$(getprop gsm.sim.state)" = 'LOADED,ABSENT' ] || { echo "Use one SIM in slot 0"; exit 1; }
sub=$(sed -n 's/^subscriptionId=//p' gateway.properties)
operator=$(sed -n 's/^operator=//p' gateway.properties)
case "$sub" in ''|*[!0-9]*) exit 1;; esac
case "$operator" in ''|*[!0-9]*) exit 1;; esac
[ "$(settings get global multi_sim_voice_call)" = "$sub" ] && [ "$(getprop gsm.sim.operator.numeric)" = "$operator," ] || { echo "SIM configuration mismatch"; exit 1; }
states=$( { timeout 4 dumpsys telephony.registry || echo failed; } | awk '/^[[:space:]]*mCallState=|^failed$/{print $1}')
[ "$states" = 'mCallState=0
mCallState=0' ] || { echo "Call state not verified idle"; exit 1; }
for f in router.jar sender.apk ims.jar voice-capable.apk start.sh env start-lan.sh u30-ims.sh module.prop key.der cert.der iphone.pin SHA256SUMS; do
    [ -s "$f" ] || exit 1
done
sha256sum -c SHA256SUMS
if pm path one.u30.lan.sender >/dev/null 2>&1; then echo "SMS package already installed; do not replace"; exit 1; fi
mkdir -m 700 /data/adb/u30-lan
for f in router.jar ims.jar start.sh env u30-ims.sh key.der cert.der iphone.pin gateway.properties; do
    cp "$f" "/data/adb/u30-lan/$f"
done
pm install --user 0 "$PWD/sender.apk"
pm grant --user 0 one.u30.lan.sender android.permission.SEND_SMS
uid=$(cmd package list packages -U --user 0 one.u30.lan.sender | sed -n 's/^package:one\.u30\.lan\.sender uid:\([0-9]*\)$/\1/p')
case "$uid" in ''|*[!0-9]*) echo "Cannot verify SMS UID"; exit 1;; esac
printf '%s\n' "$uid" > /data/adb/u30-lan/sender.uid
module=/data/adb/modules/u30lanvoicecapable
mkdir -p "$module/system/product/overlay" /data/adb/service.d
cp module.prop "$module/module.prop"
cp voice-capable.apk "$module/system/product/overlay/U30VoiceCapable.apk"
chmod 755 "$module" "$module/system" "$module/system/product" "$module/system/product/overlay"
chmod 644 "$module/module.prop" "$module/system/product/overlay/U30VoiceCapable.apk"
cp start-lan.sh /data/adb/service.d/u30-lan-gateway.sh
chmod 700 /data/adb/service.d/u30-lan-gateway.sh
echo "Fresh install staged; gateway remains disabled. Review docs before enabling and rebooting."
