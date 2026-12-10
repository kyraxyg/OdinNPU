#!/system/bin/sh
# Optional SoC spoof (opt_spoof): report the chip as SM8750 so apps that only know the
# Snapdragon 8 Elite by that name pick their NPU path. Off unless chosen in the app.
MODDIR=${0%/*}
[ -f "$MODDIR/opt_spoof" ] || exit 0
resetprop ro.soc.manufacturer QTI
resetprop ro.soc.model SM8750
resetprop ro.vendor.qti.soc_model SM8750
resetprop ro.vendor.qti.soc_id 618
