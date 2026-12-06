# Native Crashes, Sanitizers and Memory Safety

Verified July 2026 against developer.android.com/ndk, source.android.com and AOSP `main`. NDK memory pages carry the date 2026-03-06.

## 1. Tombstones

- Directory `/data/tombstones/`, files prefixed `tombstone_`. Count is capped by **`tombstoned.max_tombstone_count`**, default **32** (`system/core/debuggerd/tombstoned/tombstoned.cpp`) — older ones roll off, so pull promptly.
- Protobuf variant is written as `tombstone_%02d.pb` (the tombstone queue has `supports_proto`; the java_trace/ANR queue does not). ⚠️ The Android version that introduced `.pb` tombstones was not confirmed.
- Before Android 8.0 crashes were handled by the `debuggerd`/`debuggerd64` daemons; since 8.0 `crash_dump32`/`crash_dump64` are spawned on demand.
- Retrieve: `adb bugreport`, or `adb shell cat /data/tombstones/tombstone_XX`.
- Live process: `debuggerd <PID>` writes a full tombstone; `debuggerd -b <PID>` (`--backtrace`) dumps all thread backtraces to stdout.

### Format

```
Build fingerprint: ...            # ro.build.fingerprint
Revision: ...                     # ro.revision
ABI: 'arm64'
pid: 1234, tid: 1300, name: worker  >>> com.example.app <<<
signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0000000000000010
Abort message: '...'              # abort(), FORTIFY, stack-protector
Cause: [MTE]: Use After Free, 0 bytes into a 32-byte allocation at 0x...
backtrace:
  #00 pc 00042c98  /system/lib/libc.so (tgkill+12)
```

Read the header before the stack — it usually decides the diagnosis on its own.

### SIGSEGV codes

| Code | Meaning | Typical cause |
|---|---|---|
| `SEGV_MAPERR` | Address is not mapped | Null deref, freed pointer, garbage pointer |
| `SEGV_ACCERR` | Mapped but wrong permissions | Write to read-only, read of execute-only |
| `SEGV_MTEAERR` | MTE tag mismatch, async | See MTE below |
| `SEGV_MTESERR` | MTE tag mismatch, sync | See MTE below |

A `fault addr` in the 0x0–0xFFF range is a null dereference plus a field offset; large plausible-looking addresses mean freed or foreign memory.

## 2. Symbolization

```bash
adb logcat | $NDK/ndk-stack -sym $PROJECT/obj/local/arm64-v8a
adb logcat > /tmp/crash.txt && $NDK/ndk-stack -sym <dir> -dump /tmp/crash.txt
```

- Input **must** start with the `*** *** ***` banner line, otherwise the parser silently produces nothing.
- Symbol directories: `obj/local/<abi>` (ndk-build), `<project>/build/intermediates/cxx/<build-type>/<hash>/obj/<abi>` (AGP).
- Internally `ndkstack.py` drives **`llvm-symbolizer`** and **`llvm-readelf`** from `<ndk>/toolchains/llvm/prebuilt/<host-tag>/bin/`, can read symbols straight from an APK or from `native-debug-symbols.zip`, and matches binaries by build ID (`llvm-readelf -n`).
- Google Play runs `ndk-stack` automatically when native debug symbols are uploaded.
- AOSP alternative: `development/scripts/stack < tombstone` (available as `stack` after `lunch`).

## 3. Build flags that make crashes readable

| Flag | Why |
|---|---|
| `-Wl,--build-id=sha1` | Lets the symbolizer match binaries to symbols |
| `-Wl,--no-rosegment` | **Required** when targeting below API 29 — the pre-29 unwinder cannot unwind `--rosegment` binaries |
| `-fno-omit-frame-pointer` | Required by HWASan/ASan, and by frame-pointer call graphs in simpleperf |

Link order for correct unwinding: crtbegin → objects → static libraries → `-lunwind` → shared libraries → crtend.

`-fvisibility=hidden` and version scripts shrink binaries but, per JNI Tips, *"produce less useful stack traces on native crash"* — a deliberate trade-off, not a free win.

⚠️ `-funwind-tables` is frequently recommended online but was **not** confirmed in NDK documentation — do not present it as a documented requirement.

## 4. Choosing a tool

From [Memory error debugging and mitigation](https://developer.android.com/ndk/guides/memory-debug):

| Tool | Arch | Android | Overhead | Catches |
|---|---|---|---|---|
| PAC/BTI | 64-bit | 12+ (API 31+) | ~1% code size | ROP/JOP (mitigation only) |
| GWP-ASan | 32 and 64 | all | negligible | heap errors, low sampling rate |
| HWASan | 64-bit | API 34+ (NDK r26+) | CPU ~100%, code ~50%, memory 10–35% | everything incl. stack use-after-return; no false positives, 1/256 false negatives |
| MTE | 64-bit | select devices | low, production-viable | 1/16 false negatives |
| ASan | all | KitKat+ | CPU ~100%, code ~50%, memory ~100% | **deprecated** |

## 5. HWASan

- **arm64-v8a only**, kernel must support TBI. NDK r21+ (r26b+ for console executables), Android **API 29 (10)** and up.
- Flags: compile with `-fsanitize=hwaddress -fno-omit-frame-pointer`, link with `-fsanitize=hwaddress`.
- **`c++_shared` is mandatory** — the static STL's `new`/`delete` lack frame pointers.
- NDK 27+: `-DANDROID_SANITIZE=hwaddress` in CMake arguments is enough (incompatible with `ANDROID_USE_LEGACY_TOOLCHAIN_FILE=false`).
- **Android 14+** on a stock device: ship `lib/arm64-v8a/wrap.sh`:
  ```sh
  #!/system/bin/sh
  LD_HWASAN=1 exec "$@"
  ```
  Incompatible with `android:useAppZygote`.
- **Android 13 and below**: needs a flashed HWASan system image — ci.android.com branch `aosp-master-with-phones-throttled`, or flash.android.com. Pixel only.
- Runtime: `libclang_rt.hwasan-aarch64-android.so`. Reports go to logcat and `/data/tombstones/`, in the form `ERROR: HWAddressSanitizer: tag-mismatch on address 0x… tags: 32/3d (ptr/mem)`.

## 6. MTE

- Hardware: **ARMv9 with MTE** — Pixel 8/8 Pro/8a, Pixel 9/9 Pro/9 Pro XL/9 Pro Fold/9a, Pixel 10/10 Pro/10 Pro XL/10 Pro Fold/10a.
- Android 13+; **stack tagging from Android 14 QPR3**.
- Check: `adb shell grep mte /proc/cpuinfo` (expect `mte` in Features); from code `prctl(PR_GET_TAGGED_ADDR_CTRL, ...)` with `PR_MTE_TCF_MASK`.
- Manifest: `android:memtagMode="off|default|sync|async"` on `<application>` or a `<process>`. For debug builds put it in `app/src/debug/AndroidManifest.xml` with `tools:replace="android:memtagMode"`.
- Without rebuilding: `adb shell am compat enable NATIVE_MEMTAG_SYNC <pkg>` (or `NATIVE_MEMTAG_ASYNC`), or Developer options → App Compatibility Changes.
- SYNC fails immediately with `SIGSEGV (SEGV_MTESERR)` and a full report; ASYNC continues until the next kernel entry, then `SIGSEGV (SEGV_MTEAERR)` with lower precision and minimal overhead.
- Build with stack tagging: compile `-fsanitize=memtag -fno-omit-frame-pointer -march=armv8-a+memtag`, link `-fsanitize=memtag -fsanitize-memtag-mode=sync -march=armv8-a+memtag`.

## 7. GWP-ASan

- **Android 13 (API 33) and below** — off by default for non-system apps. **Android 14 (API 34)+ — recoverable GWP-ASan is on by default for every app.**
- Manifest `android:gwpAsanMode="never|default|always"`, minimum API **30**; can be set per `<process>`.
- Fixed cost of roughly **70 KiB RAM per process**.
- Recoverable mode: activates on about **1% of launches**, does not kill the process, the report is retrieved via `ActivityManager#getHistoricalProcessExitReasons`, disables itself after the first report, and **user SIGSEGV handlers are not invoked**.
- Tombstone line: `Cause: [GWP-ASan]: Use After Free on a 32-byte allocation at 0x…` plus allocated-by / deallocated-by stacks.

## 8. ASan (legacy)

*"As of 2023, ASan is unsupported"* — prefer HWASan. If you still need it: API 27+, ABIs arm64-v8a/armeabi-v7a/x86/x86_64, no root required. Setup is `android:debuggable="true"`, `useLegacyPackaging = true`, `libclang_rt.asan-<arch>-android.so` in `src/main/jniLibs/<abi>/`, and a `wrap.sh` in `src/main/resources/lib/<abi>/` that `LD_PRELOAD`s the runtime. Useful options: `ASAN_OPTIONS=log_to_syslog=false,allow_user_segv_handler=1`, plus `fast_unwind_on_malloc=0` for full but slow unwinding. Incompatible with C++ exceptions under `libc++_static`.

⚠️ `asan_device_setup` does not appear on the current NDK ASan page at all — it is a platform (AOSP) script; the app-facing path is `wrap.sh`.

## 9. Scudo

Default native allocator **since Android 11** for everything except memory-constrained devices (which keep jemalloc). Hardening: checksummed chunk headers, quarantine, randomization, guard pages in the secondary allocator.

Aborts on: corrupted chunk header, header race, invalid chunk state (double free), misaligned pointer, allocation/deallocation type mismatch (`malloc` freed with `delete`), size mismatch in sized delete.

Tuning via `SCUDO_OPTIONS` or `__scudo_default_options()`: `QuarantineSizeKb` (default 256 KB on 64-bit, 64 KB on 32-bit), `ZeroContents`, `DeleteSizeMismatch`, `abort_on_error`. In MTE SYNC mode it is Scudo that supplies the allocation/deallocation stacks in the report.

## 10. malloc debug

Properties: `libc.debug.malloc.options`, `libc.debug.malloc.program`, `wrap.<APP>` (API 26+).

```bash
adb shell setprop wrap.<APP> '"LIBC_DEBUG_MALLOC_OPTIONS=backtrace logwrapper"'
# several options need escaping:
adb shell setprop wrap.<APP> '"LIBC_DEBUG_MALLOC_OPTIONS=backtrace\ leak_track logwrapper"'
adb shell getprop | grep wrap
```

Options: `backtrace`, `backtrace_enable_on_signal`, `guard` / `front_guard` / `rear_guard`, `fill` / `fill_on_alloc` / `fill_on_free` (patterns 0xeb / 0xef), `free_track`, `leak_track`, `record_allocs`, `verify_pointers`, `abort_on_error`, `verbose`.

Dumping: signal `SIGRTMAX-17` (47) for backtraces, `SIGRTMAX-16` (48) for unreachable-memory search; or `am dumpheap -n <PID> /data/local/tmp/heap.txt`.

## 11. UBSan

There is **no** NDK page (`developer.android.com/ndk/guides/ubsan` is 404). From source.android.com/docs/security/test/sanitizers: *"UBSan performs compile-time instrumentation to check for various types of (non memory-safety) undefined behavior"*, covering IntSan (signed and unsigned integer overflow) and BoundsSan (static array bounds); *"IntSan and BoundsSan are also suitable for enabling in production as a security mitigation"*.

⚠️ Concrete Soong/Make flags (`sanitize: { undefined: true, misc_undefined, integer_overflow }`, `LOCAL_SANITIZE`, `SANITIZE_TARGET`) were not confirmed on that page — look them up in the relevant AOSP build docs before using.
