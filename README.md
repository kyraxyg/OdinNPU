# Odin NPU

An Android app that turns on the Hexagon NPU (CDSP) of the AYN Odin 3, step by step, on a rooted device.
It needs root (Magisk, KernelSU or APatch). Everything it installs is inside the APK; it downloads nothing.

> Use at your own risk. Not made, supported or endorsed by AYN. It loads a kernel module; a mistake can stop the
> device from booting. Only for the chip CQ8725S on kernel `6.6.87-android15-8-maybe-dirty-4k`.

Method by [yantalibal-null/Nexagon-sm8750](https://github.com/yantalibal-null/Nexagon-sm8750), boot module based on
[The412Banner/Odin3Portal-Tools](https://github.com/The412Banner/Odin3Portal-Tools). See [third_party](third_party/README.md).

## Steps

Each step checks first and is skipped when it's already done. **Run all steps** stops at the first problem.

| Step | Checks | Does |
|---|---|---|
| Device and kernel | chip `CQ8725S` (or `SM8750` when spoofed), exact kernel, `/soc/remoteproc-cdsp@32300000` in the device tree | — (blocks on anything else) |
| GPU | GL renderer is Adreno 830 | — (only warns) |
| Root access | `su` gives uid 0; root manager, SELinux mode | asks for root |
| Earlier manual installs | `/data/adb/service.d/enable-cdsp.sh`, module `npu_htp_skel` | removes them (they would load the module twice) |
| Kernel module file | built-in `.ko` sha256 | — |
| Turn on the NPU | `remoteproc-cdsp` state | `insmod` until the next restart, after a confirmation |
| Open the NPU to apps | `/dev/fastrpc-cdsp` mode, `vendor.cdsprpcd` | `chmod 0666` FastRPC and DMA-BUF heaps, live SELinux rules, restarts `cdsprpcd` |
| NPU test | the NPU loads and runs `libbenchmark_skel.so` (run from `/data/local/tmp`, where the linker allows vendor libraries); this app can open `/dev/fastrpc-cdsp` | — |
| QNN 2.50 package (optional) | module `qnn_sm8750_accel` installed | opens the download link; installs the picked file only if it is exactly Nexagon-sm8750's `qnn_sm8750_accel.zip` (sha256 `21304751…4262`) |
| Turn on at every boot | module `odinnpu` installed | builds and installs the module zip (only after the test passed) |
| Restart and check | the module's boot log says `NPU ON` | restarts, after a confirmation |

Nothing is permanent until **Turn on at every boot**: the NPU is first switched on for this session only, so a
problem is undone by a restart. The boot module has a crash guard: if a boot never finishes loading, it switches
itself off on the next boot.

## Options

- **QNN library for apps** (on): adds the firmware's own `/vendor/etc/ASR_binary/Whisper/libQnnHtpV79Skel.so` to
  `/vendor/dsp/cdsp` through the module (systemless). The NPU runs without it; apps that use Qualcomm's QNN HTP backend
  and don't ship this file look for it there. When the QNN 2.50 package is installed, its own skel is used instead, since
  the CPU-side QNN libraries and the skel must be the same version.
- **Report chip as SM8750** (on): sets `ro.soc.model`, `ro.vendor.qti.soc_id` and `/sys/devices/soc0/*` to the
  Snapdragon 8 Elite values, for apps that only know that chip name. Every app sees it.

## Build

```
./gradlew testDebugUnitTest assembleRelease
```

GitHub Actions builds the APK on every push to `main` and on pull requests (download it from the run's
**Artifacts**); a `v*` tag, such as `v1.0.1`, also attaches it to a release. The release APK is signed with the debug key. All root work is in
[`odinnpu.sh`](app/src/main/assets/odinnpu/odinnpu.sh) and the module scripts, so it can be read before running.

Licence: GPL-2.0 (the boot module is based on Odin3Portal-Tools' GPL-2.0 scripts).
