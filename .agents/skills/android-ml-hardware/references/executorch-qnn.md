# ExecuTorch + QNN (Qualcomm HTP)

Verified July 2026 against the pytorch/executorch repository and issue tracker.

## 1. Releases and the compatibility trap

**v1.0.0 GA on 18 Oct 2025**, then 1.0.1 (24 Nov 2025), 1.1.0 (27 Jan 2026), 1.2.0 (1 Apr 2026), **1.3.1 (29 May 2026) — latest as of July 2026**.

`runtime/COMPATIBILITY.md` promises backward compatibility for one following non-patch release (~6 months) and no forward compatibility at all. But `backends/qualcomm/README.md` in `main` still says verbatim: *"At present, we do not offer any backward compatibility guarantees for any APIs. We are currently in a development phase"*. In other words, **the 1.0 contract effectively does not cover the QNN backend.**

## 2. Hardware and SDK

- HTP architectures in the schema: V68, V69, V73, V75, V79, **V81**. SM8750 → v79 (8 Elite), **SM8850 → v81 (8 Elite Gen 5)**. VTCM is 8 MB on flagships.
- **The QNN SDK is pinned at 2.37.0** ("verified and recommend for stability"), with a direct download link that needs no account — **while the current QAIRT is 2.48 (June 2026)**. Taking the newer one is the fastest route to mismatch errors.
- AOT host support: **Linux x86-64 only** (Ubuntu 22.04 / CentOS Stream 9 / WSL). macOS does not build (issue #8082), native Windows does not either (#17136). NDK 26c, g++ ≥ 13.
- Android runtime artifact: `com.qualcomm.qti:qnn-runtime:2.37.0`.
- ⚠️ The `adb push` instructions list stub/skel libraries only for V69/V73/V75/V79 — **V81 is absent from the docs** even though the schema supports it.

## 3. Export workflow

```
generate_htp_compiler_spec(...)
  → generate_qnn_executorch_compiler_spec(soc_model=QcomChipset.SM8650, ...)
  → to_edge_transform_and_lower_to_qnn(...)
  → .to_executorch()
```

Key detail: `to_edge_transform_and_lower_to_qnn` accepts a **`Dict[str, nn.Module]`**, which is how prefill and decode end up as separate methods inside a single `.pte`.

The LLM path lives in `examples/qualcomm/oss_scripts/llama/`, with `--model_mode kv | hybrid | lookahead`.

## 4. Quantization

- PTQ/QAT via torchao PT2E plus `QnnQuantizer`. Schemes: 8a8w (default), 16a16w, 16a8w, **16a4w**, **16a4w_block (LPBQ)**.
- Recipes from `static_llm_quant_recipe.py`: Llama 3.2 1B/3B use `16a4w_block` with block (1,32,1,1); Gemma/Granite use block 64; **down-proj (w2) and the LM head are raised to 16a8w**.
- **SpinQuant** is available (flags r1/r2/r3; r3 defaults to True for qwen2_5-0_5b/1_5b, qwen3-1_7b, smollm2_135m). ⚠️ QuaRot was not confirmed in the QNN example.
- Automatic mixed precision search: `--quant_recipe_suggestion` emits a CSV with per-layer SQNR and a ready recipe, threshold 10 dB. The most sensitive layers are `w2_conv`, `w3_conv`, `wv_conv`.
- **Calibration is mandatory** — `--calib_tasks` via lm_eval, or `--calib_samples` in HF chat format.
- Quantized KV-cache: 8-bit in the Llama 3 3B tutorial; a 16-bit KV-cache needs HTP ≥ v73.

## 5. Hard HTP limits — the part that decides feasibility

1. **Static shapes**: fixed `max_seq_len`, `max_context_len`, `prefill_ar_len` (`model/static_llama.py`).
2. **Prefill and decode are separate graphs.** `use_weight_sharing` needs v73+; LPBQ 16a4w needs v69+.
3. **4 GB context limit.** Symptom: `Failed to find available PD for contextId ... context size estimate 4025634048`, `err 1002 / 0x3ea`. Fix by raising `num_sharding` (defaults: llama3_2-3b = 3, gemma-2b = 4, phi_4_mini = 8).
4. **AOT export costs 1–4 hours and up to ~80–100 GB of RAM+swap** for Llama 3.2 1B hybrid; the 3B tutorial states ">64 GB memory, a few hours". This is the most underestimated barrier to entry.
5. More than roughly **50 context binaries** in one `.pte` breaks loading (#14985, open).

## 6. What actually goes wrong

| Issue | Symptom |
|---|---|
| #8762 (open) | `Stub lib id mismatch: expected v2.28.2 ... detected v2.25.17` — SDK/runtime drift |
| #16415 | QNN 2.37.0 against `executorch-android-qnn` 1.0.1 → `error: 4000` |
| #9084 | `Failed to load skel, error: 1008` |
| **#15978 (open)** | `libQnnHtpV79Skel.so` calls `hmx_v73_*` → `err 1003` |
| **#13604 (open, 22 Aug 2025)** | An unsupported node raises `KeyError` in `qnn_partitioner.py:100` **instead of silently falling back to CPU** — the partitioner crashes rather than degrading |
| #8454 | `library "libQnnHtpV79Stub.so" not found` when packaging into an APK |
| #18683 (open) | `executorch-android` + `executorch-android-qnn` 1.2.0 → Duplicate Class |
| #13766 (open) | Meta-issue "Simplify qualcomm qnn backend setup", no PR |

Point #13604 is worth internalizing: on this stack an unsupported operator is a build failure, not a slow path.

## 7. What is known to work

Models: Llama3.2 1B/3B, Gemma 2B / Gemma2 2B / Gemma3 1B, Phi4-mini, Qwen2.5 0.5B/1.5B, Qwen3 0.6B/1.7B, SmolLM2/3, GLM 1.5B, Granite3.3 2B; VLMs SmolVLM 500M and InternVL3 1B. Validated on Galaxy S23/S24/S25 and OnePlus 12.

## 8. Performance numbers — read carefully

**No official tokens/s figures for ExecuTorch + QNN are published.** The single measured data point found is issue #7411, where a user got **10 tok/s versus 20 tok/s from Qualcomm AI Hub** (Llama-v3.2-3B W4A16 on 8 Gen 3).

**Do not cite `examples/models/llama/README.md`** (1B SpinQuant, 50.2 tok/s decode on OnePlus 12) as an NPU result — that is **CPU/XNNPACK**. This misattribution is common in blog posts.

## 9. Vendored reference skills

Two upstream skills are vendored alongside this one and are worth reading when working inside the ExecuTorch tree:

- `executorch-qualcomm` — build/test/develop the QNN backend, export and lowering options, adding ops, per-layer accuracy debugging, Buck-vs-CMake parity.
- `executorch-kb` — a knowledge base distilled from 2200+ issues covering QNN/XNNPACK/Vulkan/CoreML/Arm/Cadence backends, quantization recipes, runtime errors and SoC compatibility.

Both are repository-scoped: their paths and scripts assume you are inside `pytorch/executorch`.
