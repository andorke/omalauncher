---
name: android-native-cpp
description: Expert guidance on the native C/C++ layer of Android — NDK toolchain, CMake/Gradle (externalNativeBuild), ABI and STL choice, 16 KB page size compliance, prefab, packaging and loading of .so files, JNI correctness, native crash triage (tombstones, ndk-stack), sanitizers (HWASan, MTE, GWP-ASan, Scudo) and native profiling (simpleperf, heapprofd). Use when writing or reviewing JNI code, seeing UnsatisfiedLinkError / "JNI DETECTED ERROR IN APPLICATION" / SIGSEGV tombstones, configuring CMake for Android, fixing 16 KB alignment for Google Play, chasing native memory bugs or leaks, or profiling a native library on device.
---

# Android Native (C/C++) Layer

Facts below were verified against developer.android.com, source.android.com and AOSP sources in **July 2026**. Anything the research could not confirm is marked ⚠️ — re-verify before relying on it.

## Instructions

Native code on Android fails in four distinct places, and the fix lives in a different domain each time. Identify the domain first, then read the matching reference file — do not guess across domains.

| Symptom | Domain | Read |
|---|---|---|
| Build fails, wrong ABI, missing NDK/CMake, `.so` too big, Play rejects the upload | Build & packaging | `references/build-and-packaging.md` |
| `UnsatisfiedLinkError`, `library not found`, app works in debug but not from a bundle | Build & packaging | `references/build-and-packaging.md` |
| `JNI DETECTED ERROR IN APPLICATION`, reference table overflow, VM abort inside `art::` | JNI correctness | `references/jni-rules.md` |
| `SIGSEGV` tombstone, use-after-free, heap corruption, `Cause: [MTE]` / `[GWP-ASan]` | Crash & memory safety | `references/crash-and-sanitizers.md` |
| Slow native code, unclear where time goes, native memory growth | Profiling | `references/profiling.md` |

### Decision order for new native code

1. **Does this need to be native at all?** Every JNI crossing costs tens to ~100 ns and every `.so` costs APK size plus an ABI matrix. Native is justified by existing C/C++ libraries, SIMD-heavy math, or a runtime (inference, codec, crypto) — not by "it will be faster".
2. **CMake, not `ndk-build`.** `ndk-build` is *not* formally deprecated (no deprecation notice on its page as of July 2026, and no `deprecat` hit in changelogs r25–r30), but CMake is the documented default for new code. Do not mix both in one module — that is explicitly unsupported.
3. **Pin your toolchain.** AGP 9.3 defaults to NDK `28.2.13676358`, which is neither the LTS (`r27d` = 27.3.13750724) nor current stable (`r29` = 29.0.14206865). Set `android.ndkVersion` and `externalNativeBuild.cmake.version` explicitly.
4. **Pick the STL once, for the whole process.** CMake defaults to `c++_static`, `ndk-build` to `none`. One shared library → static is fine. Two or more → `c++_shared`, always. Mixing runtimes is an ODR violation: memory allocated in one `.so` and freed in another, exceptions that never get caught.
5. **Assume 16 KB pages.** Since 1 Nov 2025 Play requires 16 KB support for anything targeting Android 15+, and since 31 Aug 2025 Play requires targetSdk ≥ 35 — so the requirement is effectively universal. NDK r28+ aligns by default; below that you add linker flags. Details and verification commands in the build reference.

### Non-negotiable JNI rules

These four cause the majority of JNI aborts. Full treatment in `references/jni-rules.md`.

- **Release what you Get.** `GetStringUTFChars`, `Get<Type>ArrayElements` and friends are *not* released when the native method returns. `isCopy == false` does not mean "no cleanup needed" — it means the object is pinned and the GC cannot move it until you Release.
- **Cache `jclass` as a global ref, never as a local one.** `jmethodID`/`jfieldID` are opaque, not references — never pass them to `NewGlobalRef`.
- **Every thread you `AttachCurrentThread` must `DetachCurrentThread` before it exits**, and its local references are not freed until it does.
- **JNI does not throw.** `Throw`/`ThrowNew` only set a pending exception; execution continues. Check `ExceptionCheck()` — with a pending exception only a short whitelist of JNI calls is legal.

Turn on CheckJNI while developing: `adb shell setprop debug.checkjni 1` (applies to processes started afterwards, logs `Late-enabling CheckJNI`). It is on by default on the emulator and for `android:debuggable="true"` apps. It catches invalid Modified UTF-8, wrong field/method IDs, JNI calls inside a critical section, and calls made with a pending exception — but it deliberately does **not** check access restrictions, because those do not apply to native code.

### Crash triage in one pass

1. Pull the tombstone: `adb shell cat /data/tombstones/tombstone_XX` (or `adb bugreport`). Keep count in mind — `tombstoned.max_tombstone_count` defaults to 32, older ones roll off.
2. Read the header before the stack: `signal`, `code`, `fault addr`. `SEGV_MAPERR` = address not mapped (null deref, freed pointer, garbage). `SEGV_ACCERR` = mapped but wrong permissions. `SEGV_MTESERR`/`SEGV_MTEAERR` = MTE tag mismatch. A `Cause:` line, when present, usually names the bug outright.
3. Symbolize: `adb logcat | $NDK/ndk-stack -sym <symbol-dir>`. Input must start with the `*** *** ***` banner or the parser silently does nothing. Symbol dirs are `obj/local/<abi>` (ndk-build) or `<project>/build/intermediates/cxx/<build-type>/<hash>/obj/<abi>` (AGP). NDK r29's `ndk-stack` also accepts `native-debug-symbols.zip` directly and matches binaries by build ID.
4. If the stack is truncated or nonsense, the build is at fault: `-Wl,--build-id=sha1` is needed for symbol lookup, and `-Wl,--no-rosegment` is **required** when targeting below API 29 because the pre-29 unwinder cannot handle `--rosegment` binaries.

### Choosing a memory-safety tool

| Want | Use | Cost | Requires |
|---|---|---|---|
| Catch everything during development | **HWASan** | CPU ~2×, memory 10–35% | arm64-v8a only, API 29+, `c++_shared`, and on Android ≤13 a HWASan system image |
| Production-viable detection | **MTE** | low | ARMv9 hardware (Pixel 8 and later), Android 13+; stack tagging from Android 14 QPR3 |
| Free, always-on sampling | **GWP-ASan** | ~70 KiB per process | On by default from Android 14 in recoverable mode; `android:gwpAsanMode` from API 30 |
| Legacy | ASan | CPU ~2×, memory ~2× | Unsupported since 2023 — prefer HWASan |

Scudo has been the default native allocator since Android 11 and aborts on double free, sized-delete mismatch, corrupted chunk headers and misaligned pointers — many "random" crashes are Scudo doing its job.

## Constraints and gotchas worth knowing up front

- **`useLegacyPackaging = null` (the default) means uncompressed, page-aligned `.so` when `minSdk >= 23`.** This is why the same code can pass locally and fail from a Play bundle: in AGP 8.3–8.5 apps are 16 KB aligned by default but bundletool does not zipalign, so the app installs from APK and fails from bundle.
- **Duplicate `.so` names across dependencies** are resolved with `packaging { jniLibs { pickFirsts += "..." } }` — but the real fix is `-fvisibility=hidden` or a version script so only `JNI_OnLoad` is exported. The NDK docs recommend this explicitly to avoid symbol collisions between libraries in one app.
- **Private platform libraries are blocked by the dynamic linker since API 24** — `libandroid_runtime.so`, `libcutils.so`, platform `libcrypto.so`/`libssl.so`. `System.loadLibrary`, `DT_NEEDED` and `dlopen` all fail identically; the `debug.ld.greylist_disabled` escape hatch is ignored from API 31.
- **Minimum supported API level is 21.** armeabi-v7a, arm64-v8a, x86 and x86_64 are all still supported with no deprecation notice; riscv64 exists in the sysroot but is explicitly **not** a supported ABI.
- **`@CriticalNative` changes the ABI** — no `JNIEnv*`, no `jclass`, no managed objects anywhere in the signature. It is a public CTS-tested API only from Android 14, and on Android 8–11 it requires explicit `RegisterNatives`. Getting this wrong is a `VerifyError` or a crash, not a slowdown.
- ⚠️ Not confirmed by the research pass, verify before use: explicit C++23 status in NDK r29/r30; Rust support in the NDK (no changelog hits r11–r30); official LTO/ThinLTO guidance (no NDK page exists — only changelog notes that mixing LTO objects across LLVM versions breaks); the default CMake version under AGP 9.x; prefab constraints on STL/min API; the `-funwind-tables` requirement; `asan_device_setup` for apps (absent from the current NDK ASan page).

## Reference files

| File | Contents |
|---|---|
| `references/build-and-packaging.md` | NDK/AGP/CMake versions, ABI, STL, 16 KB page size end-to-end, prefab, debug symbols, packaging, `.so` loading and all documented `UnsatisfiedLinkError` causes |
| `references/jni-rules.md` | Reference tables and lifetimes, strings and arrays, critical sections, `JNI_OnLoad`/`RegisterNatives`, threading, exceptions, CheckJNI, exact AOSP error strings, JNI bridge cost |
| `references/crash-and-sanitizers.md` | Tombstone format and retrieval, signal codes, symbolization, unwinding flags, HWASan / MTE / GWP-ASan / ASan / Scudo / malloc debug |
| `references/profiling.md` | simpleperf, Perfetto heapprofd and `linux.perf`, `dumpsys meminfo`, what native memory does and does not show up in |
