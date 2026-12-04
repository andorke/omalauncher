# Measurement, Thermals and Memory Budgeting

Verified July 2026 where marked; the measurement section is the least verified part of this skill — ⚠️ items need checking against developer.android.com before you rely on them.

## 1. What to measure

| Metric | Why |
|---|---|
| TTFT (time to first token) | What the user actually perceives as latency |
| Prefill tok/s | Compute-bound; where NPU/GPU helps |
| Decode tok/s | Bandwidth-bound; where the CPU is competitive |
| Inter-token latency | Smoothness; averages hide stalls |
| Peak and steady-state memory | Decides whether lmkd kills you |
| Power draw | Decides whether the feature is usable for more than a minute |

The most common reporting failure is a single "tokens/s" number with no prefill/decode split and no prompt length. `llama-bench` separates them (`pp` and `tg`) — demand the same rigour from any third-party figure.

## 2. Memory accounting

`adb shell dumpsys meminfo <pkg>` — key rows are Native Heap, Dalvik Heap, Graphics, GL/EGL mtrack, Unknown.

⚠️ The following matches how mmap accounting works but was not re-verified during research:
- PSS splits shared pages proportionally; USS counts only private pages; RSS counts everything resident.
- **A memory-mapped GGUF shows up as file-backed clean pages**, in Private/Shared Clean rather than Native Heap. That is why an app "using 300 MB" can have a 2 GB model mapped.
- `/proc/<pid>/smaps_rollup` and `/proc/<pid>/status` (`VmRSS`, `VmHWM`) are more precise.
- GPU and DSP buffers go through dmabuf and are invisible to Java-level APIs — use `dmabuf_dump`.

## 3. Thermals

⚠️ This whole subsection is from memory and needs verification:
- `PowerManager.getThermalHeadroom(int forecastSeconds)` — API 30+; `addThermalStatusListener` / `THERMAL_STATUS_*`; `getThermalHeadroomThresholds` (API 35, ⚠️ unconfirmed). NDK equivalents `AThermal_*` in `thermal.h`.
- `adb shell dumpsys thermalservice` shows current status and temperatures. ⚠️ The exact override syntax (`cmd thermalservice override-status N`) is unconfirmed.
- Sustained Performance Mode (`Window.setSustainedPerformanceMode`) locks in a lower but maintainable performance level — appropriate for long inference sessions.

**Why a cold benchmark lies**: the first seconds run at boost clocks with full residency on big cores; then skin temperature rises and frequencies drop. Practice: warm up, repeat N times, report the steady state rather than the peak, **do not measure while charging** (charging itself heats the device), use airplane mode and fixed screen brightness, and record ambient temperature. A growing `±` spread in `llama-bench` is your throttling signal.

## 4. Energy

⚠️ Unverified: `dumpsys batterystats --reset` plus Battery Historian; `dumpsys powerstats` / PowerStats HAL with ODPM rails (mostly Pixel-only). The poor-man's version is sampling `/sys/class/power_supply/battery/current_now` and `voltage_now` — but the **sign of `current_now` differs between vendors**. Always measure on battery, never over USB.

## 5. Tracing

- Perfetto (`record_android_trace`, ftrace events `cpu_frequency`, `thermal_temperature`, sched, GPU frequency) shows *where* performance was lost: clocks, thread migration, memory pressure.
- `simpleperf record -p <pid>` for the native library; `--call-graph fp` needs frame pointers and unstripped symbols.
- `taskset` to pin to the big cluster — often needs userdebug or root.
- `dumpsys gfxinfo` is about UI jank only and is irrelevant to inference.

For the tooling details see the `android-native-cpp` skill, `references/profiling.md`.

## 6. Quantization arithmetic

Bits per weight follow from the block layout (this is arithmetic, not measurement):

| Type | Layout | bpw |
|---|---|---|
| Q4_0 | 32 weights: 16 bytes + fp16 scale = 18 bytes | **4.5** |
| Q8_0 | 32 bytes + fp16 scale = 34 bytes | **8.5** |
| Q4_K_M | 256-weight superblocks, hierarchical scales/mins | ≈ 4.8–4.9 ⚠️ verify in `ggml-common.h` |
| Q5_K_M | same family | ≈ 5.7 ⚠️ |
| Q6_K | same family | ≈ 6.56 ⚠️ |

MXFP4 is confirmed as a supported type in both the OpenCL and Hexagon backends.

`bytes ≈ params × bpw / 8`, i.e. roughly **0.6 GB per billion parameters at Q4_K_M**:

| Model | ~Q4_K_M | ~Q8_0 |
|---|---|---|
| 1B | ~0.7 GB | ~1.1 GB |
| 3–4B | ~2.0–2.5 GB | ~3.5–4.3 GB |
| 7–8B | ~4.5–5.0 GB | ~8.5 GB |

⚠️ These are computed, not published file sizes — take actual sizes from the model cards (ggml-org, bartowski, unsloth).

## 7. KV-cache

```
kv_bytes = 2 × n_layers × n_kv_heads × head_dim × seq_len × bytes_per_element
```

The 2 is K and V. **GQA changes everything**: Llama 3.2 1B has 8 KV heads against 32 attention heads, so the cache is four times smaller than a naive estimate. Take `n_layers`, `n_kv_heads` and `head_dim` from the model's `config.json` — do not guess.

The conclusion holds without exact numbers: **at 8–32K context the KV-cache becomes comparable to the weights of a small model**, and it is the cache, not the weights, that hits the ceiling on a 12–16 GB phone.

llama.cpp flags: `-c` / `--ctx-size`, `--cache-type-k` / `-ctk`, `--cache-type-v` / `-ctv` (q8_0 halves it against f16). ⚠️ Whether `-fa` is required for a quantized V-cache in current versions is unconfirmed.

Total budget = weights + KV-cache + compute buffers + runtime overhead.

## 8. Android memory mechanics

- **mmap** lets you "load" a model larger than free RAM — pages arrive lazily into the page cache. Under memory pressure clean file pages are evicted first and re-read from flash, which produces stalls mid-generation. `--no-mmap` trades predictability for a higher load-time peak. ⚠️ `--mlock` on Android runs into `RLIMIT_MEMLOCK` without privileges — unconfirmed.
- **ART heap limits do not apply to native memory.** `android:largeHeap`, `getMemoryClass()` and `dalvik.vm.heapgrowthlimit` govern the managed heap; weights mapped natively bypass all of them. You will not see `OutOfMemoryError` — lmkd will kill you instead.
- **lmkd** (verified, [source.android.com/docs/core/perf/lmkd](https://source.android.com/docs/core/perf/lmkd)): since Android 10 it uses **PSI monitors** rather than the in-kernel LMK driver (vmpressure produced too many false positives). It kills by `oom_score_adj` — under light pressure processes with adj ≥ 800 (cached), under critical pressure anything. Properties: `ro.lmk.use_psi` (default true), `ro.lmk.psi_partial_stall_ms` (70 ms), `ro.lmk.psi_complete_stall_ms` (700 ms), `ro.lmk.thrashing_limit` (100%), `ro.lmk.kill_heaviest_task`. **That last one is aimed straight at this workload: a process holding 4 GB is the first candidate.** A foreground service raises priority but does not save you under critical pressure.
- **16 KB page size** (verified): since 1 Nov 2025 Play requires it for anything targeting Android 15+. Any project embedding llama.cpp, ExecuTorch or LiteRT is all-native, so this is a mandatory checklist item — details in the `android-native-cpp` skill.
- **Storage**: multi-gigabyte models belong in app-specific directories (no permissions, removed with the app). Through Play, only AI Packs — ≤ 1.5 GB per pack, ≤ 4 GB per app, and no native libraries inside a pack. Cold-start mmap speed is bounded by UFS read throughput.
