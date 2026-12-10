#!/system/bin/sh
# Odin NPU: start the Hexagon NPU after boot. Crash guard: if the last attempt never finished
# (device crashed while loading), switch this module off instead of trying again (no boot loop).
MODDIR=${0%/*}
LOG=$MODDIR/npu.log
if [ -f "$MODDIR/.attempt" ]; then
  echo "$(date '+%F %T') last attempt did not finish -> module switched off (switch it on in the app or Magisk to retry)" >> "$LOG"
  rm -f "$MODDIR/.attempt"; touch "$MODDIR/disable"; sync
  exit 0
fi
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done
sleep 10
touch "$MODDIR/.attempt"; sync
NPU_KO="$MODDIR/enable_cdsp_own.ko" NPU_LOG="$LOG" /system/bin/sh "$MODDIR/npu-on.sh"
rm -f "$MODDIR/.attempt"; sync
if [ -f "$MODDIR/opt_spoof" ]; then
  D=/data/local/tmp/odinnpu_spoof; mkdir -p "$D"
  echo -n 618 > "$D/soc_id"; echo -n SM8750 > "$D/machine"
  mount --bind "$D/soc_id" /sys/devices/soc0/soc_id 2>/dev/null
  mount --bind "$D/machine" /sys/devices/soc0/machine 2>/dev/null
fi
exit 0
