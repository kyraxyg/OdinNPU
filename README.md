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
| Turn on the NPU | `remoteproc-cdsp` state | `insmod` until the next restart, after a confirmation |; if the module is loaded but the CDSP is stopped or crashed, offers an **experimental** restart of the CDSP (`recovery`/`state` in sysfs), after a confirmation |
| Open the NPU to apps | `/dev/fastrpc-cdsp` mode, `vendor.cdsprpcd` | `chmod 0666` FastRPC and DMA-BUF heaps, live SELinux rules for every app domain (`untrusted_app_all`) on the labels the device really uses (read with `stat -c %C`; `vendor_qdsp_device` on the Odin 3), restarts `cdsprpcd` |
| NPU test | the NPU loads and runs `libbenchmark_skel.so` (run from `/data/local/tmp`, where the linker allows vendor libraries); this app can open `/dev/fastrpc-cdsp` (the step fails if apps are still refused). Waits up to 60 s and never kills the test; known errors get a one-line explanation | — |
| QNN 2.50 package (optional) | module `qnn_sm8750_accel` installed | opens the download link; installs the picked file only if it is exactly Nexagon-sm8750's `qnn_sm8750_accel.zip` (sha256 `21304751…4262`) |
| Turn on at every boot | module `odinnpu` installed | builds and installs the module zip (only after the test passed) |
| Restart and check | the module's boot log says `NPU ON` | restarts, after a confirmation |

Nothing is permanent until **Turn on at every boot**: the NPU is first switched on for this session only, so a
problem is undone by a restart. The boot module has a crash guard: if a boot never finishes loading, it switches
itself off on the next boot.

## Diagnostics

Once root is granted, a read-only panel shows what the kernel log and sysfs say about the CDSP. None of it changes the device,
and anything missing is shown as unknown, not as an error:

- **FastRPC fuse gate:** on some devices (seen on the Retroid Pocket 6) the FastRPC driver refuses CDSP sessions because of a
  "part defective" fuse bit, even when the CDSP is running. The app looks for the driver's `cdsp_status` line in `dmesg`.
  It is not known yet whether the Odin 3 has this gate. The app never patches the driver.
- **Kernel log:** whether `remote processor … is now up` and `opened rpmsg channel for cdsp` were logged, and any CDSP crash.
- **CDSP recovery and firmware:** `/sys/class/remoteproc/<cdsp>/recovery` (when `disabled`, a crashed CDSP stays down until a
  restart) and `firmware` (should be `cdsp.mdt`).
- **Available memory** (`MemAvailable`).

## Notes for apps that use the NPU

These were measured on the Retroid Pocket 6 (Hexagon v73) by
[puzzled-pancake/rp6-npu-unlock](https://github.com/puzzled-pancake/rp6-npu-unlock); they have not been measured on the
Odin 3 (Hexagon v79) yet.

- **Don't kill a running NPU session** (`kill -9`): its session leaks and every later one hangs until a restart.
- **Memory:** loading a model needs DMA memory that can't be reclaimed. If it can't be allocated, the kernel panics and the
  device restarts. Check `MemAvailable` before loading (model peak plus ~0.7 GB). One session can map about 4 GB.
- **`0x80000406 … No such file or directory`** means the skel file was not found (often a wrong `ADSP_LIBRARY_PATH`), not
  that the NPU is locked.
- **LLMs:** the NPU speeds up prompt processing (prefill); token generation is mostly CPU work. With llama.cpp's Hexagon
  backend the Odin 3 file is `libggml-htp-v79.so`.
- **Heat:** the maker may have kept the CDSP off for battery or heat reasons. Watch the temperature under long loads.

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
