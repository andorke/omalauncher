---
name: android-ml-hardware
description: Expert guidance on Android hardware for running local models on device — SoC and accelerator landscape (Qualcomm Hexagon/HTP, Adreno, MediaTek NPU, Google Tensor, Exynos), choosing between llama.cpp, ExecuTorch+QNN and LiteRT/LiteRT-LM, backend selection (CPU/NEON/KleidiAI, Vulkan, OpenCL, NPU), quantization and memory budgeting (KV-cache, mmap, lmkd), on-device benchmarking and thermal throttling. Use when picking a runtime or backend for on-device LLM inference, estimating whether a model fits a phone, building llama.cpp or ExecuTorch for Android, debugging QNN/HTP errors, migrating off NNAPI, or measuring tokens/s, TTFT and memory on a real device.
---

# Android Hardware for Local Models

Verified July 2026 against vendor documentation, engine repositories and issue trackers. ⚠️ marks items the research could not confirm.

## Instructions

### The one rule that decides most architecture questions

**Prefill is compute-bound; decode is memory-bandwidth-bound.** NPUs and GPUs win on prefill. On decode, a well-built CPU path is frequently as fast or faster, because autoregressive generation reads all active weights per token with almost no arithmetic to hide the latency.

Three independent sources agree: arXiv 2607.05475 ("Is Your NPU Ready for LLMs?", July 2026), measured OpenCL numbers in llama.cpp discussion #23736, and the author of llama.cpp's OpenCL backend in #16606. Practical ceiling: `tokens/s ≈ effective_bandwidth / bytes_read_per_token`. A 4B model in Q4 is roughly 2.4 GB, so on ~85 GB/s the theoretical cap is about 35 tok/s and reality lands at 50–70% of that.

So never answer "use the NPU, it's faster". Ask what the workload actually is: long prompts and RAG lean on prefill, chat-style generation leans on decode.

### Runtime selection

| Situation | Runtime | Backend | Trade-off |
|---|---|---|---|
| Prototype, any phone, GGUF from Hugging Face | **llama.cpp** | CPU, `-march=armv8.7a` | Lowest barrier, best portability. Fine for 1–3B. The default for most cases. |
| Squeeze the CPU further | llama.cpp | CPU + `GGML_CPU_KLEIDIAI=ON` | Flag is **OFF by default**, and KleidiAI only accelerates **Q4_0/Q8_0** — Q4_K_M gets nothing |
| Long prompts, RAG, summarization | llama.cpp | **OpenCL on Adreno** | Prefill ×3.7…×20 measured; decode can be *slower* than CPU. Maintained by Qualcomm. Adreno 750+ |
| Same on Mali | llama.cpp | Vulkan | Works but undocumented in `docs/android.md`; no cooperative-matrix on mobile GPUs, no Mali-specific tuning in tree |
| Energy efficiency, offloading the CPU, Snapdragon | llama.cpp | **Hexagon** (`GGML_HEXAGON`) | Upstream since 22 Oct 2025, actively developed, still labelled experimental. Needs Hexagon SDK |
| Production on Snapdragon, best quantization tooling | **ExecuTorch + QNN** | HTP | Strongest quantization story. Cost: AOT export only on Linux x86-64, 1–4 hours and up to ~100 GB RAM, static shapes, 4 GB context limit, no BC guarantees on the backend |
| Cross-vendor NPU without vendor SDKs | **LiteRT CompiledModel** | QNN / NeuroPilot / Exynos | Qualcomm and MediaTek are GA. One API, Play delivery. Cost: Google ecosystem, `.tflite` conversion, 1.5 GB AI Pack limit |
| LLM as a product, minimum plumbing | **LiteRT-LM** + `.litertlm` | auto CPU/GPU/NPU | Ready-made orchestration, tool calling, OpenAI-compatible server. Still 0.x — the API breaks between minors |
| Existing MediaPipe code | MediaPipe LLM Inference | CPU/GPU | **Maintenance-only since 12 Jun 2026.** Do not start new work here |
| Own weights on Pixel TPU | Google Tensor ML SDK | Tensor G5 | **Beta, by application**, G5 only, AOT only |
| GenAI without your own weights | ML Kit GenAI / Gemini Nano | AICore | Zero integration cost, zero control — you cannot load your own model |
| Anything on NNAPI | — | — | **Deprecated in Android 15.** In Android 17 direct NPU access also requires `FEATURE_NEURAL_PROCESSING_UNIT` in the manifest |

### Before promising performance, check the memory budget

1. **Weights**: `bytes ≈ params × bpw / 8`. Q4_0 is exactly 4.5 bpw (32-weight block: 16 bytes + fp16 scale = 18 bytes); Q8_0 is 8.5 bpw; Q4_K_M is roughly 4.8–4.9 bpw. Rule of thumb for Q4_K_M: **~0.6 GB per billion parameters**.
2. **KV-cache**: `2 × n_layers × n_kv_heads × head_dim × seq_len × bytes_per_element`. Take the real values from the model's `config.json` — GQA changes the answer dramatically (Llama 3.2 1B has 8 KV heads against 32 attention heads, so the cache is four times smaller than a naive estimate). At 8–32K context the cache rivals the weights of a small model, and it — not the weights — is what breaks a 12 GB phone.
3. **Plus** compute buffers and runtime overhead. `ActivityManager.MemoryInfo.availMem` is always far below `totalMem`.
4. **Remember lmkd**: since Android 10 it uses PSI monitors and kills by `oom_score_adj`, with `ro.lmk.kill_heaviest_task` making the process holding 4 GB the first candidate. A foreground service raises priority but does not save you under critical pressure. And because weights are mapped natively, ART heap limits never apply — you get killed, not an `OutOfMemoryError`.

### Anything native here inherits the NDK rules

llama.cpp, ExecuTorch and LiteRT all ship native libraries, so 16 KB page alignment, ABI filters, STL choice and `UnsatisfiedLinkError` triage apply in full. Use the `android-native-cpp` skill for that layer — it is not duplicated here.

## Reference files

| File | Contents |
|---|---|
| `references/soc-and-npu-access.md` | SoC landscape 2025–2026, what each vendor actually exposes to developers, memory bandwidth and why it is the ceiling |
| `references/llama-cpp-android.md` | CPU/KleidiAI, Vulkan, OpenCL and Hexagon backends, build recipe, `llama-bench`, measured numbers with their caveats |
| `references/executorch-qnn.md` | Release status, SDK pinning, export workflow, quantization recipes, hard HTP limits, the errors people actually hit |
| `references/litert-stack.md` | LiteRT and CompiledModel, NPU availability by vendor, LiteRT-LM, MediaPipe status, NNAPI deprecation, Play delivery limits |
| `references/measurement-and-memory.md` | What to measure and how, thermal throttling, energy, quantization arithmetic, KV-cache, mmap and lmkd behaviour |

## Things that are commonly stated and are wrong

- *"NPU is always faster."* Wrong for decode — see the rule at the top.
- *"KleidiAI speeds up my Q4_K_M model."* It does not; only Q4_0 and Q8_0 are covered, and the flag is off by default.
- *"ExecuTorch does 50 tok/s on the NPU."* The 50.2 tok/s figure in `examples/models/llama/README.md` is **CPU/XNNPACK**, not HTP. No official HTP tokens/s numbers are published.
- *"llama.cpp's Hexagon backend is N times faster than CPU."* The upstream documentation publishes HTP numbers (Llama-3.2-1B-Instruct-Q4_0: pp128 ≈ 169 t/s, tg64 ≈ 51.5 t/s on HTP v79) but **no CPU baseline on the same device** — the honest claims are energy efficiency and CPU offload, not a speed multiplier.
- *"NNAPI is the way to reach the NPU."* Deprecated in Android 15; LiteRT is the current public path.
- *"MediaPipe is the Google-recommended LLM path."* Maintenance-only since June 2026; LiteRT-LM replaces it.
