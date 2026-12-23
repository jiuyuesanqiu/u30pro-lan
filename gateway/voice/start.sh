#!/system/bin/sh
set -eu
cd /data/adb/u30-lan
. ./env
umask 077
exec /data/adb/magisk/busybox flock -n lock /system/bin/app_process /system/bin one.u30.voice.Gateway
