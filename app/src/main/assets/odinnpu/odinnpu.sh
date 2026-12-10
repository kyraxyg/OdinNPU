#!/system/bin/sh
# Odin NPU app helper. Run as root: sh odinnpu.sh <command> [args]
# Prints key=value lines; the app reads them. Changes nothing unless the command says so.
KERNEL=6.6.87-android15-8-maybe-dirty-4k
KO_SHA=a06279d165713227cb8ee0e36967ccb83309278d814de34979953e5253815c1c
MOD=/data/adb/modules/odinnpu
MOD_UPD=/data/adb/modules_update/odinnpu
SKEL_SRC=/vendor/etc/ASR_binary/Whisper/libQnnHtpV79Skel.so
SKEL_DST=/vendor/dsp/cdsp/libQnnHtpV79Skel.so
QNN=/data/adb/modules/qnn_sm8750_accel
QNN_UPD=/data/adb/modules_update/qnn_sm8750_accel
QNN_SHA=213047518b39ab76f89cdd89368b701ad0c13a1d16bbc3603e0b97b570584262
TMP=/data/local/tmp/odinnpu

cdsp_state() {
  for r in /sys/class/remoteproc/remoteproc*; do
    if [ "$(cat "$r/name" 2>/dev/null)" = "32300000.remoteproc-cdsp" ]; then cat "$r/state"; return; fi
  done
  echo absent
}
yn() { if "$@"; then echo yes; else echo no; fi; }
root_manager() {
  if command -v magisk >/dev/null 2>&1; then echo "magisk $(magisk -v 2>/dev/null) ($(magisk -V 2>/dev/null))"
  elif [ -x /data/adb/ksud ]; then echo "kernelsu $(/data/adb/ksud -V 2>/dev/null)"
  elif [ -x /data/adb/apd ]; then echo "apatch $(/data/adb/apd -V 2>/dev/null)"
  else echo unknown; fi
}
policy() { # live SELinux rules, same as the module's sepolicy.rule
  rules="allow untrusted_app fastrpc_device chr_file { read write open ioctl getattr map }
allow untrusted_app vendor_xdsp_device chr_file { read write open ioctl getattr map }
allow untrusted_app dmabuf_system_heap_device chr_file { read write open ioctl getattr map }
allow untrusted_app adsprpcd_file dir { read open search getattr }
allow untrusted_app adsprpcd_file file { read open getattr map execute }"
  if command -v magiskpolicy >/dev/null 2>&1; then P=magiskpolicy
  elif [ -x /data/adb/ap/bin/magiskpolicy ]; then P=/data/adb/ap/bin/magiskpolicy
  elif [ -x /data/adb/ksud ]; then
    echo "$rules" | while read -r r; do /data/adb/ksud sepolicy patch "$r" >/dev/null 2>&1; done; echo policy=ksud; return
  else echo policy=none; return; fi
  echo "$rules" | while read -r r; do $P --live "$r" >/dev/null 2>&1; done
  echo policy=ok
}
mode() { stat -c '%a %U:%G' "$1" 2>/dev/null || echo missing; }
install_zip() { # module zip with Magisk, KernelSU or APatch
  if command -v magisk >/dev/null 2>&1; then magisk --install-module "$1"
  elif [ -x /data/adb/ksud ]; then /data/adb/ksud module install "$1"
  elif [ -x /data/adb/apd ]; then /data/adb/apd module install "$1"
  else echo install=no_manager; return 1; fi
}

case "$1" in
status)
  echo "uid=$(id -u)"
  echo "soc=$(getprop ro.soc.model)"
  echo "soc_maker=$(getprop ro.soc.manufacturer)"
  echo "model=$(getprop ro.product.model)"
  echo "build=$(getprop ro.build.display.id)"
  echo "kernel=$(uname -r)"
  echo "kernel_ok=$([ "$(uname -r)" = "$KERNEL" ] && echo yes || echo no)"
  echo "dt_node=$(yn [ -e '/proc/device-tree/soc/remoteproc-cdsp@32300000' ])"
  echo "dt_status=$(tr -d '\0' 2>/dev/null < '/proc/device-tree/soc/remoteproc-cdsp@32300000/status')"
  echo "cdsp=$(cdsp_state)"
  echo "ko_loaded=$(yn grep -q '^enable_cdsp_kcfi ' /proc/modules)"
  echo "fastrpc=$(mode /dev/fastrpc-cdsp)"
  echo "dmaheap=$(mode /dev/dma_heap/system)"
  echo "cdsprpcd=$(getprop init.svc.vendor.cdsprpcd)"
  echo "selinux=$(getenforce 2>/dev/null)"
  echo "root=$(root_manager)"
  echo "mod_ver=$(grep '^version=' $MOD/module.prop 2>/dev/null | cut -d= -f2)"
  echo "mod_pending=$(yn [ -f $MOD_UPD/module.prop ])"
  echo "mod_disabled=$(yn [ -f $MOD/disable ])"
  echo "mod_remove=$(yn [ -f $MOD/remove ])"
  echo "mod_skel=$(yn [ -f $MOD/system/vendor/dsp/cdsp/libQnnHtpV79Skel.so ])"
  echo "mod_spoof=$(yn [ -f $MOD/opt_spoof ])"
  echo "mod_log=$(tail -n 1 $MOD/npu.log 2>/dev/null)"
  echo "skel_src=$(yn [ -f $SKEL_SRC ])"
  echo "skel_dst=$(yn [ -f $SKEL_DST ])"
  echo "old_script=$(yn [ -f /data/adb/service.d/enable-cdsp.sh ])"
  echo "old_skel_mod=$(yn [ -d /data/adb/modules/npu_htp_skel ] && [ ! -f /data/adb/modules/npu_htp_skel/remove ])"
  echo "pub_cdsprpc=$(yn grep -qx 'libcdsprpc.so' /vendor/etc/public.libraries.txt)"
  echo "qnn_mod=$(yn [ -f $QNN_UPD/module.prop ] || { [ -f $QNN/module.prop ] && [ ! -f $QNN/remove ]; })"
  echo "qnn_pending=$(yn [ -f $QNN_UPD/module.prop ])"
  echo "qnn_lib=$(yn [ -f /vendor/lib64/libQnnHtp.so ])"
  ;;
cleanup) # earlier manual installs that would load the module a second time or duplicate the skel
  rm -f /data/adb/service.d/enable-cdsp.sh
  [ -d /data/adb/modules/npu_htp_skel ] && touch /data/adb/modules/npu_htp_skel/remove
  echo cleanup=ok
  ;;
load) # $2 = module file. Starts the NPU until the next restart.
  st=$(cdsp_state)
  if [ "$st" = "running" ]; then echo load=already; exit 0; fi
  [ "$(uname -r)" = "$KERNEL" ] || { echo load=kernel; exit 1; }
  [ -e '/proc/device-tree/soc/remoteproc-cdsp@32300000' ] || { echo load=no_node; exit 1; }
  if grep -q '^enable_cdsp_kcfi ' /proc/modules; then echo load=loaded_not_running; echo "state=$st"; exit 1; fi
  [ "$(sha256sum "$2" | cut -d' ' -f1)" = "$KO_SHA" ] || { echo load=bad_file; exit 1; }
  mkdir -p $TMP && cp "$2" $TMP/enable_cdsp_own.ko && chmod 644 $TMP/enable_cdsp_own.ko
  out=$(/system/bin/insmod $TMP/enable_cdsp_own.ko 2>&1); rc=$?
  [ -n "$out" ] && echo "insmod_out=$(echo "$out" | tail -n 1)"
  i=0; while [ $i -lt 30 ] && [ "$(cdsp_state)" != "running" ]; do sleep 1; i=$((i+1)); done
  st=$(cdsp_state)
  echo "insmod_rc=$rc"
  [ "$st" = "running" ] && echo load=ok || { echo load=failed; echo "state=$st"; exit 1; }
  ;;
access) # opens the NPU to apps until the next restart
  for n in /dev/fastrpc-cdsp /dev/fastrpc-cdsp-secure /dev/dma_heap/system /dev/dma_heap/qcom,system; do
    [ -e "$n" ] && chmod 0666 "$n"
  done
  policy
  stop vendor.cdsprpcd 2>/dev/null; start vendor.cdsprpcd 2>/dev/null
  i=0; while [ $i -lt 10 ] && [ "$(getprop init.svc.vendor.cdsprpcd)" != running ]; do sleep 1; i=$((i+1)); done
  echo "cdsprpcd=$(getprop init.svc.vendor.cdsprpcd)"
  echo "fastrpc=$(mode /dev/fastrpc-cdsp)"
  ;;
ping) # $2 = npu_ping binary. Asks the NPU to load and run a stock code module.
  # Run from /data/local/tmp: the linker lets programs there load vendor libraries (libcdsprpc.so);
  # from an app's own folder it refuses them.
  mkdir -p $TMP && cp "$2" $TMP/npu_ping && chmod 755 $TMP/npu_ping
  $TMP/npu_ping; echo "ping_rc=$?"
  ;;
install) # $2 = module zip
  install_zip "$2"; rc=$?
  [ $rc -eq 0 ] && echo install=ok || { echo install=failed; echo "rc=$rc"; exit 1; }
  ;;
qnn) # $2 = qnn_sm8750_accel.zip from Nexagon-sm8750, picked by the user
  [ "$(sha256sum "$2" | cut -d' ' -f1)" = "$QNN_SHA" ] || { echo qnn=bad_file; exit 1; }
  install_zip "$2"; rc=$?
  [ $rc -eq 0 ] || { echo qnn=failed; echo "rc=$rc"; exit 1; }
  # its QNN 2.50 skel must win over the stock one our module adds (stub and skel versions must match)
  rm -f $MOD/system/vendor/dsp/cdsp/libQnnHtpV79Skel.so $MOD_UPD/system/vendor/dsp/cdsp/libQnnHtpV79Skel.so
  echo qnn=ok
  ;;
qnn_remove) [ -d $QNN ] && touch $QNN/remove; rm -rf $QNN_UPD; echo qnn_remove=ok ;;
enable) rm -f $MOD/disable $MOD/.attempt; echo enable=ok ;;
uninstall)
  [ -d $MOD ] && touch $MOD/remove
  rm -rf $MOD_UPD
  echo uninstall=ok
  ;;
reboot) svc power reboot 2>/dev/null || reboot ;;
*) echo "usage: odinnpu.sh status|cleanup|load KO|access|ping BIN|install ZIP|qnn ZIP|qnn_remove|enable|uninstall|reboot"; exit 2 ;;
esac
