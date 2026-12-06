# Build, Packaging and Loading

Verified July 2026 against developer.android.com, github.com/android/ndk wiki and AOSP. ⚠️ marks unconfirmed items.

## 1. Toolchain versions

| Channel | Version | `ndkVersion` string |
|---|---|---|
| LTS (2024 LTS) | r27d | `27.3.13750724` |
| Stable (rolling) | r29 | `29.0.14206865` |
| Pre-release | r30 beta 2 | `30.0.15729638-beta2` |

Both supported branches are marked "Supported until r30 is released". Release cadence: rolling roughly quarterly, LTS yearly (usually Q3); an LTS lives at least a year or until the next LTS RC.

**AGP 9.3.0** (July 2026): minimum and default Gradle 9.5.0, Build Tools 36.0.0, JDK 17, max API level 37, **default NDK `28.2.13676358`**. That default is neither LTS nor stable — pin it:

```kotlin
android {
    ndkVersion = "27.3.13750724"
    externalNativeBuild { cmake { version = "3.31.6" } }
}
```

CMake versions available in the SDK repository: 3.6.4111459, 3.10.2.4988404, 3.18.1, 3.22.1, 3.30.3/4/5, 3.31.0/1/4/5/6, 4.0.2/3, 4.1.0/1/2. ⚠️ `install-ndk` docs still claim projects without an explicit version build with CMake 3.10.2; with r28+ requiring CMake ≥ 3.10.0 and 4.x shipping in the SDK this looks stale — pin explicitly rather than trusting the default. ⚠️ CMake 4.x incompatibility with old `cmake_minimum_required` values was not verified.

### Changelog items that bite

- **r28** — 16 KB compatibility is on by default: `PAGE_SIZE` is no longer defined for arm64-v8a and x86_64, and shared libraries align to 16k. Opt out with `APP_SUPPORT_FLEXIBLE_PAGE_SIZES` (ndk-build) / `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES` (CMake) set to `false`.
- **r28** — minimum CMake for the NDK toolchain file raised 3.6.0 → **3.10.0**; non-NDK binder headers removed (pass the aidl include path manually when using the NDK aidl backend); weak API references now work for libc APIs, which can collide with hand-written polyfills.
- **r28b** — `libz.a`/`libdl.a` no longer built with LTO (fixed link failures from LLVM version desync).
- **r29** — LLVM `clang-r563880c`; `ndk-stack` finds symbols by build ID even when filenames differ and accepts `native-debug-symbols.zip` in `--sym`; `llvm-lipo` removed. Announcements section is empty — no deprecations, no ABI removals, no min-API bump.
- **r30 beta 2** — LLVM `clang-r574158b`; fixed runtime segfault with LTO plus nested exception handlers, compiler hang at `-O3` on ARM, LLDB reading `.so` when it is the last APK entry.

## 2. API levels and ABIs

Minimum supported OS is **API 21 (Lollipop)** since r26 (API 19/20 dropped there; API 19 was last supported by r25, API 16–18 by r23).

Supported ABIs: **armeabi-v7a, arm64-v8a, x86, x86_64** — no deprecation notice on the ABI page. armeabi (ARMv5) and MIPS were removed in r17. **riscv64** ships as a sysroot but is explicitly "not supported… not yet a supported Android ABI. It will not be built by default".

Gradle and ndk-build build all non-deprecated ABIs when `abiFilters` is unset.

## 3. C++ runtime (STL)

Options: `c++_shared`, `c++_static`, `none`, `system` (deprecated since r18).
Defaults: **CMake → `c++_static`**, **ndk-build → `none`**, **clang invoked directly → `c++_shared`**.

Rule, quoted: *"If all of your application's native code is contained in a single shared library, we recommend using the static runtime"* / *"If your application includes multiple shared libraries, you should use `libc++_shared.so`"*.

*"An application should not use more than one C++ runtime… The various STLs are not compatible with one another."* Violating this gives ODR breakage: memory allocated in one library and freed in another, exceptions that unwind into nothing, duplicated code.

`libc++` is not a system library — if you use `libc++_shared.so` you must ship it.

C++ standard: CMake defaults to clang's default (C++14), so set `CMAKE_CXX_STANDARD`; ndk-build uses `APP_CPPFLAGS += -std=c++17`. Since r26 libc++ comes straight from the LLVM toolchain, so the achievable standard tracks the clang version. ⚠️ No explicit statement about C++23 support was found; note that the NDK release process classifies bugs in unfinished C++ standard versions as non-blocking.

⚠️ Rust in the NDK: no `rust` hit anywhere in changelogs r11–r30 and no Rust toolchain ships in the NDK. The dedicated Android developer page was not checked — treat as unverified.

## 4. 16 KB page size

Source: developer.android.com/guide/practices/page-sizes (updated 2026-07-13).

**Requirement, quoted:** *"Starting November 1st, 2025, all new apps and updates to existing apps submitted to Google Play and targeting Android 15+ devices must support 16 KB page sizes on 64-bit devices."*

Because Play's target API policy has required targetSdk ≥ 35 for new apps and updates since 31 August 2025 (≥ 36 from 31 August 2026), anything shipping updates in 2026 falls under the 16 KB rule.

### Verify

```bash
zipalign -v -c -P 16 4 app.apk          # Build-Tools 35.0.0+, expect "Verification successful"
check_elf_alignment.sh app.apk          # prints ALIGNED / UNALIGNED per arm64-v8a .so
llvm-objdump -p lib.so | grep LOAD      # every LOAD must be align 2**14 or higher
llvm-readelf -l lib.so | grep RELRO     # GNU_RELRO must be present — in EVERY .so
bundletool dump config --bundle=app.aab | grep alignment   # expect PAGE_ALIGNMENT_16K
adb shell getconf PAGE_SIZE             # 16384 on a 16 KB device
```

APK Analyzer (`Build > Analyze APK...`) shows an **Alignment** column for `lib`, and Studio lint flags unaligned `.so`.

RELRO matters for a non-obvious reason: *"Combining a RELRO-enabled section with a non-RELRO-enabled section (from another object file) on the same page crashes an app."*

### Fix

- **NDK r28+** compiles 16 KB-aligned by default — nothing to do.
- **NDK r27 and below** — note the dashes, not underscores:
  ```
  -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384
  ```
  ndk-build: `LOCAL_LDFLAGS += ...`; CMake: `target_link_options(${CMAKE_PROJECT_NAME} PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")`.
- **AGP ≥ 8.5.1** is required when shipping uncompressed libraries so the zip entries land on a 16 KB boundary.
- **The AGP 8.3–8.5 trap, quoted:** *"apps are 16 KB aligned by default. However, bundletool does not zipalign APKs by default. So, the app may appear to work, but when built from a bundle in Play, it won't install."*
- Workaround for AGP ≤ 8.5.0 — compress the libraries: `packaging { jniLibs { useLegacyPackaging = true } }`; for AGP ≤ 8.0 also `android.bundle.enableUncompressedNativeLibs=false`. Google warns this inflates installed size and raises install-failure risk.
- **Prebuilt libraries must be recompiled the same way and reimported.** `libc++_shared.so` from r26 and below may be unaligned — either use the aligned canary builds of LTS r23/r25 or link libc++ statically (respecting the one-STL rule).

### Code changes

Drop `PAGE_SIZE` and hardcoded `4096`; use `getpagesize()` or `sysconf(_SC_PAGESIZE)`. Audit `mmap()` and anything else needing page-aligned arguments. `PAGE_SIZE` is undefined in 16 KB mode on r27+.

### Test

- Emulator system images: "Google APIs Experimental 16 KB Page Size" (ARM64 and x86_64), under Android VanillaIceCream or newer.
- Developer option **"Boot with 16KB page size"**: Pixel 8/8 Pro/8a (Android 15 QPR1+), Pixel 9/9 Pro/9 Pro XL (15 QPR2+), Pixel 9a (Android 16+).
- Cuttlefish; Samsung Remote Test Lab.

### Backcompat mode

PackageManager enables 16 KB backcompat when the app contains 4 KB-aligned ELF LOADs or 4 KB-aligned uncompressed ELFs in the zip, and warns on first launch. Toggles:

```bash
adb shell setprop bionic.linker.16kb.app_compat.enabled true|false|fatal
adb shell setprop pm.16kb.app_compat.disabled false|true
```

`fatal` arrived in Android 17 and aborts any incompatible binary immediately. Manifest `android:pageSizeCompat="enabled|disabled"` suppresses the warning.

## 5. CMake integration

Toolchain file: `<NDK>/build/cmake/android.toolchain.cmake`. *"Android does not support CMake's built-in NDK support"* — only `CMAKE_TOOLCHAIN_FILE`.

| Variable | Notes |
|---|---|
| `ANDROID_ABI` | Required; set by Gradle — do not touch by hand |
| `ANDROID_PLATFORM` (`ANDROID_NATIVE_API_LEVEL`) | Matches `minSdkVersion`; set by Gradle |
| `ANDROID_STL` | Default `c++_static` |
| `ANDROID_ARM_MODE` | Default `thumb` |
| `ANDROID_ARM_NEON` | On for armeabi-v7a |
| `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES` | 16 KB opt-out |
| `ANDROID_USE_LEGACY_TOOLCHAIN_FILE` | Default `ON`; docs advise against `OFF` — the new file has behavioural regressions and never reached parity |

Everything else goes through `defaultConfig.externalNativeBuild.cmake.arguments`.

## 6. prefab (native dependencies as AAR)

Consuming AARs: AGP 4.0+. Publishing native AARs: AGP 4.1+.

```kotlin
// consumer
android { buildFeatures { prefab = true } }
// publisher
android {
    buildFeatures { prefabPublishing = true }
    prefab { create("mylibrary") { headers = "src/main/cpp/mylibrary/include" } }
}
```

One Prefab package per dependency; a package holds one or more modules; a module is a shared, static or header-only library. By convention package name = Maven artifact name, module name = C/C++ library name. Tool version override: `android.prefabVersion=2.0.0` in `gradle.properties`.

CMake finds packages via `CMAKE_FIND_ROOT_PATH` (set by Gradle):

```cmake
find_package(curl REQUIRED CONFIG)
target_link_libraries(app curl::curl)
```

ndk-build is supported too. ⚠️ Constraints on matching STL / minimum API between publisher and consumer are not stated on the docs page — verify separately.

## 7. Debug symbols and packaging

`debugSymbolLevel` (AGP 4.2+): `none` (default), `symbol_table`, `full`.

```groovy
android { buildTypes { release { ndk { debugSymbolLevel 'symbol_table' } } } }
```

AGP strips binaries when building APKs; exclude paths via `jniLibs.keepDebugSymbols`. Play accepts `native-debug-symbols.zip` and runs `ndk-stack` on incoming crashes automatically.

**Deprecated in AGP 8.5.0**: `ndk { cFlags, jobs, ldLibs, moduleName, stl }` — put flags in `CMakeLists.txt` / `Application.mk` instead. `abiFilters` is *not* deprecated; unset means all available ABIs are built and packaged.

**Packaging**, quoted from the AGP reference: `useLegacyPackaging: Boolean?` — *"If null, .so files will be uncompressed and page-aligned when minSdk >= 23."* Other members: `excludes`, `pickFirsts`, `keepDebugSymbols`, `testOnly`.

`pickFirsts` is the supported way to resolve identically-named `.so` files coming from different dependencies: *"only the first native library found with that path gets packaged"*.

Manifest `extractNativeLibs` default depends on `minSdkVersion` and AGP version; since AGP 4.2.0 the `useLegacyPackaging` DSL replaces it.

⚠️ LTO/ThinLTO: no official NDK page exists. Known hazards from changelogs — LTO objects mixed across LLVM/NDK versions cause link failures (r28b fix), and LTO with nested exception handlers segfaulted until r30 beta. Do not quote size-reduction numbers; none were confirmed.

## 8. Loading `.so` at runtime

`System.loadLibrary("fubar")` loads `libfubar.so`. Call it from a static initializer; if the app has many native methods, load from `Application` so it happens early.

*"older versions of Android had bugs in PackageManager that caused installation and update of native libraries to be unreliable"* — hence ReLinker/SoLoader. Modern rule of thumb from bionic docs: for pre-API-23 support use ReLinker or SoLoader, *"or, if you don't have too many dependencies, it can be easiest to simply link all of your code into one big library"*.

Prefer `RegisterNatives()` from `JNI_OnLoad()` over lazy name-based binding, and *"build with a version script (preferred) or use `-fvisibility=hidden` so that only your `JNI_OnLoad` is exported… avoids potential collisions with other libraries loaded into your app"*.

### Linker behaviour by API level

- **API 22**: lookup order switched depth-first → breadth-first.
- **API 23**: libraries split into a **global group** (main executable, `LD_PRELOAD`, anything with `DF_1_GLOBAL` via `-z global`) and a **local group** (breadth-first transitive closure of `DT_NEEDED`). Global is searched first.
- **API 23**: `RTLD_LOCAL` is honoured — and it is the *default*. Symbols from such a library are not visible to later `dlopen` calls (as opposed to `DT_NEEDED` references).
- **API 23**: loading `.so` straight from the APK works with `android:extractNativeLibs="false"`, provided the entry is **uncompressed and page-aligned**. `dlopen` accepts `"my_zip_file.zip!/libs/libstuff.so"` under the same conditions.
- **API 24**: private platform libraries are enforced. *"non-public libraries are not accessible regardless of the way code tries to load them: `System.loadLibrary()`, `DT_NEEDED` entries, and direct calls to `dlopen(3)` will all work exactly the same"*. The old greylist (`libandroid_runtime.so`, `libcutils.so`, `libcrypto.so`, `libssl.so`) applied only to targetSdk < 24; the `debug.ld.greylist_disabled` property worked on API 26–30 and *"is ignored on devices running API level 31 and later"*. Apps must never link platform `libcrypto`/`libssl`, even on older platforms.

### Documented `UnsatisfiedLinkError` causes

| # | Cause | Enforced from |
|---|---|---|
| 1 | Private / non-NDK platform library in `DT_NEEDED` or `dlopen` | API 24 |
| 2 | Missing section headers | API 24 |
| 3 | Text relocations | API 23 |
| 4 | Invalid `DT_NEEDED` entries | API 23 |
| 5 | Missing SONAME | API 23 |
| 6 | Simultaneously writable and executable segments | API 26 |
| 7 | Invalid ELF header / section headers | API 26 |
| 8 | File in the APK not named `lib*.so` (not copied by `extractNativeLibs`) | API ≤ 35 |
| 9 | Compressed or unaligned `.so` with `extractNativeLibs="false"` | — |
| 10 | Missing transitive dependency on pre-API-23 devices | < API 23 |
| 11 | No `.so` for the device ABI (over-narrow `abiFilters`/splits) | practice, not a doc quote |
| 12 | Native method not registered / signature mismatch — throws at call time, not load time | — |

16 KB problems do **not** surface as `UnsatisfiedLinkError`: they show up as a crash or as backcompat mode with a first-launch warning.

⚠️ Sections of the bionic doc not read end-to-end during research: dlopen/dlsym logging for apps (API 26+), `dlclose` versus thread-locals with non-trivial destructors, ELF TLS (API 29+), RELR relative relocations, `LD_DEBUG`. ⚠️ The term `classloader-namespace` was not verified against source.android.com — the enforcement mechanics above are quoted from bionic, but do not put that specific namespace name into code comments without checking.
