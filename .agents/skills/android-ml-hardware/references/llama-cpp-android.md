# llama.cpp on Android

Verified July 2026 against the ggml-org/llama.cpp repository (PRs, sources, docs).

## 1. CPU — still the default

### KleidiAI

- Merged in PR **#11390** (chaxu01, ARM) on **20 Feb 2025**. Build pins `KLEIDIAI_COMMIT_TAG "v1.24.0"`.
- Mechanism: an extra buffer type `CPU_KLEIDIAI` that **repacks weights at load time**. Visible in the log as `load_tensors: CPU_KLEIDIAI model buffer size = ...`.
- **Only Q4_0 and Q8_0 are accelerated** (MUL_MAT, GET_ROWS) plus F32/F16 paths. **Q4_K is not supported** — verified in source. The popular Q4_K_M therefore gains nothing.
- Micro-kernels: `neon_dotprod`, `neon_i8mm`, `sve_dotprod`, `sve_i8mm`, `sme_dot`, `sme2_mopa`, selected at runtime; SME is gated by `GGML_KLEIDIAI_SME`.
- **`GGML_CPU_KLEIDIAI` defaults to OFF.** So does `GGML_LLAMAFILE`; `GGML_CPU_ARM_ARCH` defaults to empty.

### Repacking

Online Q4_0 repacking landed in PR #10446 (7 Dec 2024). The separate `Q4_0_4_4/4_8/8_8` types no longer exist; `GGML_CPU_REPACK` is ON by default.

### ISA on Oryon

Oryon is **ARMv8.7-A, not ARMv9**. That means **no SVE/SVE2**, but dotprod (mandatory since v8.4) and **i8mm (mandatory since v8.6)** are present. The correct target is `-march=armv8.7a` **without** `+sve`, exactly as `docs/android.md` shows. ⚠️ SME2 presence in Gen 5's Oryon is not officially claimed — do not assume it.

## 2. Vulkan

- Flag `-DGGML_VULKAN=ON`; for cross-compilation `GGML_VULKAN_SHADERS_GEN_TOOLCHAIN` is essential (the shader generator builds for the host).
- **Vulkan is not mentioned in `docs/android.md` at all** — it is not an officially supported Android path.
- **coopmat/coopmat2 are unavailable on mobile GPUs** — neither Adreno nor Mali expose `VK_KHR_cooperative_matrix`. The mobile route is `VK_KHR_shader_integer_dot_product` (PR #12135).
- Qualcomm-specific tuning exists in tree (vendorID `0x5143`, large matmul tiles disabled). There is no equivalent for Mali.
- Field report (discussion #23193, 17 May 2026, Pixel 9 Pro XL / Mali-G715, Gemma 2 2B Q5_K_M): CPU ~1–2 t/s versus Vulkan 7–8 t/s. ⚠️ The 1–2 t/s CPU baseline for a 2B model is anomalously low and almost certainly a build without dotprod/i8mm — treat the implied "5–6×" as unreliable.

## 3. OpenCL (Adreno, maintained by Qualcomm)

- PR **#10693** by lhez (Qualcomm), merged **13 Dec 2024**, actively maintained since — e.g. #26050 "cache compiled cl_program on disk", merged 24 Jul 2026.
- GPUs: Adreno 750, 810, 830, **840**, X1-85, X2-90.
- Types go well beyond Q4_0: Q1_0, Q4_0/1, Q5_0/1, Q8_0, **Q4_K, Q5_K, Q6_K, MXFP4, IQ4_NL**. No exotic extensions like `cl_qcom_ml_ops` are needed; the target is OpenCL 3.0.
- Build needs NDK `26.3.11579264`, OpenCL-Headers in the sysroot, the ICD loader for arm64-v8a, and `libOpenCL.so` in the sysroot.

**Measured (discussion #23736, 26 May 2026, SD 8 Elite / Adreno 830):**

| Model | GPU pp512 | GPU tg128 | CPU pp512 | CPU tg128 |
|---|---|---|---|---|
| Qwen2.5-Coder-1.5B Q8_0 | 579 t/s | 21.3 t/s | 24.17 t/s | 7.95 t/s |
| Qwen2.5-Coder-7B Q4_K_M | 89.19 t/s (×3.7) | **6.60 t/s** | — | **7.95 t/s** |

Note the second row: on the 7B model GPU decode is **17% slower than CPU**. The author of the OpenCL integration says outright in #16606 that GPUs on phones are a poor idea and the CPU is usually better.

## 4. Hexagon / HTP — upstream

- PR **#16547** "Add experimental ggml-hexagon backend for the Hexagon NPU" by max-krasnyansky (Qualcomm), merged **22 Oct 2025**. Roughly 95 merged PRs mentioning "hexagon" since — actively developed.
- **Documentation lives in [`docs/backend/snapdragon/`](https://github.com/ggml-org/llama.cpp/blob/master/docs/backend/snapdragon/README.md)** — there is no `docs/backend/HEXAGON.md`.
- Requirements: Hexagon SDK Community 6.4.0+ (6.6+ on Windows); easiest via docker `ghcr.io/snapdragon-toolchain/arm64-android:v0.7`. Preset `cmake --preset arm64-android-snapdragon-release`.
- Architecture: `libggml-hexagon` on the CPU plus `libggml-htp-vNN.so` on the NPU, selected at runtime. A session is a Process Domain, `domain-id 3` (cDSP), over FastRPC. **HTP v73/v75/v79/v81.**
- Ops: MUL_MAT/MUL_MAT_ID, ADD/SUB/MUL/ADD_ID, RMS_NORM, ROPE, GLU/SWIGLU, SOFTMAX, later ARGSORT/DIV/SQR/SQRT/SUM_ROWS/GEGLU. SET_ROWS/GET_ROWS are deliberately not offloaded.
- Types: **F32, Q4_0, Q8_0, MXFP4**, with repacking into non-host buffers.
- Limits: one session maps ~3.5 GB, in practice 2048 MB per device. 4B → 1 session, 8B → 2, 20B → 4 (`GGML_HEXAGON_NDEV`). Environment: `GGML_HEXAGON_NDEV/NHVX/HOSTBUF/VERBOSE/PROFILE/OPFILTER`.

**Official numbers** (README, build 6a8cf8914, HTP v79): Llama-3.2-1B-Instruct-Q4_0, ngl 99, 4 threads, mmap 0 → **pp128 = 169.42 ± 1.75 t/s, tg64 = 51.54 ± 1.13 t/s**. gpt-oss-20b Q4_0 across 4 HTPs → pp ≈ 51.25, tg ≈ 18.39.

**There is no CPU baseline on the same device in the documentation.** Any "NPU is N× faster" statement cannot be sourced from upstream. The defensible claims are energy efficiency and freeing the CPU.

Forks: **zhouwg/ggml-hexagon** was never accepted upstream and has been dormant since 15 Jul 2025. ⚠️ chraac's fork status unconfirmed.

## 5. Build recipe

From `docs/android.md`:

```bash
cmake .. \
  -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 \
  -DCMAKE_C_FLAGS="-march=armv8.7a" -DCMAKE_CXX_FLAGS="-march=armv8.7a" \
  -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF
```

OpenMP is disabled because CMake cannot express it as a dependency here; llamafile does not work on Android. Run with `LD_LIBRARY_PATH=lib ./bin/llama-simple` — RPATH is not honoured.

`GGML_CPU_ALL_VARIANTS` plus `GGML_BACKEND_DL` is what makes "one binary for every phone" work; at runtime use `--list-devices` and `--device`.

## 6. Benchmarking with `llama-bench`

Flags: `-p` prefill (default 512), `-n` generation (default 128), `-pg` combined, `-d` KV depth before measuring, `-t` threads, `-r` repetitions (default 5), `-fa on|off|auto`, `-o csv|json|md|sql`.

- **`pp` is compute-bound** → this is where GPU/NPU pays off.
- **`tg` is bandwidth-bound** → the CPU is often competitive.
- A growing `±` spread across repetitions is a practical throttling indicator.
- From #23736: 4 threads pinned to cores 0–3 beat 6 threads — cluster affinity matters more than thread count.

⚠️ Whether `-fa` is required for a quantized V-cache in current versions was not confirmed (`tools/main/README.md` returned 404 during research) — check the current docs path.
