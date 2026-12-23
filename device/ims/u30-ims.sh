#!/system/bin/sh
# Optional Magisk boot hook. Independent of the gateway, no retries after a write.
set -eu
umask 077
cd /data/adb/u30-lan
[ "$(getprop ro.product.model)" = MU5358 ] || exit 0
sub=$(sed -n 's/^subscriptionId=//p' gateway.properties)
operator=$(sed -n 's/^operator=//p' gateway.properties)
case "$sub" in ''|*[!0-9]*) exit 0;; esac
case "$operator" in ''|*[!0-9]*) exit 0;; esac
paired() { [ -f enable-ims ] && [ -s iphone.pin ] && [ -s ims.jar ]; }
ready() {
    [ "$(getprop sys.boot_completed)" = 1 ] &&
    [ "$(getprop gsm.sim.state)" = 'LOADED,ABSENT' ] &&
    [ "$(getprop gsm.sim.operator.numeric)" = "$operator," ] &&
    [ "$(settings get global multi_sim_voice_call)" = "$sub" ]
}
paired || exit 0
for attempt in $(seq 1 60); do
    if ready; then
        # Let vendor SIM setup settle, then recheck before changing the preference.
        sleep 5
        paired && ready || exit 0
        states=$( { timeout 4 dumpsys telephony.registry || echo failed; } |
            awk '/^[[:space:]]*mCallState=|^failed$/{print $1}')
        [ "$states" = 'mCallState=0
mCallState=0' ] || exit 0
        . ./env
        export CLASSPATH="$PWD/ims.jar"
        timeout 10 app_process /system/bin one.u30.voice.RestoreVoice
        exit 0
    fi
    sleep 2
done
