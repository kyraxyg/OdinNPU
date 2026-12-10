# Third-party sources

| File | From | Notes |
|---|---|---|
| `mod.c`, `mod_meta.S` | [yantalibal-null/Nexagon-sm8750](https://github.com/yantalibal-null/Nexagon-sm8750) (via [The412Banner/Odin3Portal-Tools](https://github.com/The412Banner/Odin3Portal-Tools) `npu/src`) | Source of `enable_cdsp_own.ko`. Nexagon-sm8750 states no licence; ask its author before redistributing builds publicly. |
| `app/src/main/assets/odinnpu/module/enable_cdsp_own.ko` | Odin3Portal-Tools `npu/prebuilt`, sha256 `a06279d1…5c1c` | Rebuilt byte-for-byte from the source above by that repo's `build.sh` (clang/lld 21.1.8). |
| `app/src/main/jniLibs/arm64-v8a/libnpu_ping.so` | Odin3Portal-Tools `npu/prebuilt/npu_ping` (from `tools/npu_ping.c`), sha256 `ffbc0a3e…bf5f` | Renamed so Android installs it as an executable. |
| `assets/odinnpu/module/*.sh`, `META-INF/` | Based on Odin3Portal-Tools `npu/magisk` (GPL-2.0) | Changed: accepts SM8750 as chip name, opens the DMA-BUF heaps, restarts `vendor.cdsprpcd`, adds `sepolicy.rule` and the optional QNN skel and SoC-name options. |
