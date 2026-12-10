# Odin NPU install checks. Runs inside Magisk/KernelSU/APatch's installer.
KERNEL=6.6.87-android15-8-maybe-dirty-4k
SOC=$(getprop ro.soc.model)
case "$SOC" in CQ8725S|SM8750) ;; *) abort "! Unsupported chip: $SOC" ;; esac
[ "$(uname -r)" = "$KERNEL" ] || abort "! Unsupported kernel: $(uname -r)"
[ -e "/proc/device-tree/soc/remoteproc-cdsp@32300000" ] || abort "! No CDSP node in the device tree"

# Optional: put the stock QNN HTP V79 skel where vendor.cdsprpcd looks for it.
# The stock firmware keeps it only in /vendor/etc/ASR_binary/Whisper.
SKEL_SRC=/vendor/etc/ASR_binary/Whisper/libQnnHtpV79Skel.so
SKEL_DIR=$MODPATH/system/vendor/dsp/cdsp
QNN_MOD=/data/adb/modules/qnn_sm8750_accel
if [ -f "$MODPATH/opt_skel" ]; then
  if [ -f /data/adb/modules_update/qnn_sm8750_accel/module.prop ] || { [ -f $QNN_MOD/module.prop ] && [ ! -f $QNN_MOD/remove ]; }; then
    ui_print "- QNN 2.50 package installed: its own skel is used"
  elif [ -f "$SKEL_SRC" ]; then
    mkdir -p "$SKEL_DIR"
    cp -f "$SKEL_SRC" "$SKEL_DIR/libQnnHtpV79Skel.so"
    ui_print "- QNN skel added to /vendor/dsp/cdsp"
  else
    ui_print "- QNN skel not in this firmware, skipped"
  fi
fi

set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/post-fs-data.sh" 0 0 0755
set_perm "$MODPATH/npu-on.sh" 0 0 0755
set_perm "$MODPATH/enable_cdsp_own.ko" 0 0 0644
if [ -f "$SKEL_DIR/libQnnHtpV79Skel.so" ]; then
  set_perm "$SKEL_DIR/libQnnHtpV79Skel.so" 0 0 0644 u:object_r:adsprpcd_file:s0
fi
ui_print "- Odin NPU: the NPU turns on about 10 s after each boot"
