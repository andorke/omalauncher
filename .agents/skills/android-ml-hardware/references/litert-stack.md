# LiteRT, LiteRT-LM, MediaPipe and the End of NNAPI

Verified July 2026. Documentation moved: `ai.google.dev/edge/*` now 301-redirects to **`developers.google.com/edge/*`**.

## 1. NNAPI is dead

Quoted from the [migration guide](https://developer.android.com/ndk/guides/neuralnetworks/migration-guide) (updated 6 Mar 2026): *"The Neural Networks API (NNAPI) is deprecated. It was introduced in Android 8.1 … and deprecated in Android 15."* The stated reason is that transformer and diffusion models appear faster than platform-level infrastructure can be updated.

**Android 17 (June 2026): apps with `targetSdk` = 17 that need direct NPU access must declare `FEATURE_NEURAL_PROCESSING_UNIT` in the manifest.** This covers the LiteRT NPU delegate, vendor SDKs and NNAPI alike. It is new and easy to miss.

⚠️ Amusing detail: the migration guide still links to `tensorflow.org/lite`, i.e. it lags the rebrand.

## 2. LiteRT

- Rebranded from TensorFlow Lite on 4 Sep 2024. Repository: [google-ai-edge/LiteRT](https://github.com/google-ai-edge/LiteRT).
- Maven (checked 28 Jul 2026): `com.google.ai.edge.litert:litert` → **2.1.6** (1 Jul 2026); `litert-gpu` → 1.4.2.
- **Old artifacts are frozen**: `org.tensorflow:tensorflow-lite` sits at 2.17.0, last updated **9 Jan 2025**. Still published, no new versions. The exception is Play Services, where `play-services-tflite` remains.
- The `.tflite` format is unchanged and the Interpreter API is preserved.

## 3. LiteRT Next / CompiledModel

Blog, 28 Jan 2026: *"Advanced acceleration capabilities have fully graduated into the LiteRT production stack"* — "Next" is no longer a separate alpha branch. ⚠️ There is no formal "GA" statement on the CompiledModel API itself, but the alpha labels are gone.

What it provides: GPU acceleration through **ML Drift** (claimed 1.4× faster than TFLite; GA on Android/iOS/macOS/Windows/Linux/Web), a single path to NPUs across vendors, automatic backend selection, async execution via sync fences, and zero-copy interop. Languages: C++, Kotlin, Python.

### NPU availability

| Vendor | Status |
|---|---|
| Qualcomm (QNN) | **GA**, SoCs SM8450…**SM8850**, AOT and on-device |
| MediaTek (NeuroPilot) | **GA** |
| Samsung (Exynos AI LiteCore) | available, AOT and on-device |
| Intel OpenVINO | available (desktop) |
| **Google Tensor** | **Beta, by application**, AOT only — no JIT |
| AI Edge Portal (NPU benchmarking) | private preview |

Google's "100× faster than CPU and 10× faster than GPU" claim is marketing with no stated measurement conditions. The only concrete figure published: FastVLM-0.5B on 8 Elite Gen 5 — TTFT 0.12 s, >11 000 tok/s prefill, >100 tok/s decode ([blog, 24 Nov 2025](https://developers.googleblog.com/unlocking-peak-performance-on-qualcomm-npu-with-litert/)). That is a tiny model; do not extrapolate.

### Delivery through Play

Play **AI Packs** for AOT models, plus Play Feature Delivery for vendor runtimes. **Play for On-device AI (PODAI) is beta**, with hard limits: an AI pack is ≤ **1.5 GB**, the whole app ≤ **4 GB**, and *"AI packs only contain models. Java/Kotlin and native libraries are not allowed."*

## 4. LiteRT-LM

[github.com/google-ai-edge/LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM) — a "production-ready orchestration layer" that powers Gemini Nano in Chrome, Chromebook Plus and Pixel Watch.

Releases: v0.13.1 (4 Jun 2026), **v0.14.0 (~10 Jul 2026)**, v0.15.0-alpha0 (~13 Jul 2026). **Still 0.x despite the "production-ready" wording — expect API breakage between minors.**

Backends: CPU, GPU (Metal on iOS since 0.12.0), NPU. Models: Gemma, Llama, Phi-4, Qwen, and specifically **Gemma 4 12B**. v0.13.0 added an OpenAI-compatible server; v0.11.0 added Gemma 4 MTP with ">2× faster decode".

**The `.litertlm` format** is a single container holding TFLite models (sections `embedder`, `prefill_decode`, `prefill`, `decode`), SentencePiece/HF tokenizers, and LLM plus system metadata. Built with `litert-lm-builder`.

⚠️ Version discrepancy: Google Maven shows `com.google.ai.edge.litertlm:litertlm` only at **0.0.0-alpha05 (24 Oct 2025)**, far behind GitHub v0.14.0. Which artifact is current for Android was not resolved — check before wiring a build.

## 5. MediaPipe — maintenance only

Quoted from the [LLM Inference page](https://developers.google.com/edge/mediapipe/solutions/genai/llm_inference) (12 Jun 2026): ***"The MediaPipe LLM Inference API (Android, iOS, and Web) is now in maintenance-only mode"***, with migration to LiteRT-LM recommended. The word "deprecated" is avoided, but the meaning is the same. It accepts both `.task` and `.litertlm`.

Models currently listed: Gemma-3n E2B/E4B, Gemma-3 1B, Gemma-2 2B. The source is now the **HuggingFace LiteRT Community**; Kaggle is no longer referenced.

[Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) (1.0.16, 24 Jun 2026, on Play and the App Store) is a working reference and benchmarking tool; its model list lives in `model_allowlist.json`.

## 6. Model generations

**Gemma 3n** (26 Jun 2025) introduced two mechanisms worth knowing:
- **MatFormer** — nested sub-models (E4B contains E2B).
- **Per-Layer Embeddings** — PLE parameters are generated separately and cached in storage, *"kept out of the model memory space"*. E2B physically loads >5B parameters but has an **effective memory load of ~1.91B**. Google's stated footprints: **2 GB (E2B) and 3 GB (E4B)**. Context 32K; text, image and audio.

But 3n is no longer the newest: **Gemma 4 shipped 31 Mar 2026** (E2B, E4B, 31B, 26B-A4B), Gemma 4 MTP on 16 Apr 2026, Gemma 4 12B Unified on 3 Jun 2026. For new work, Gemma 4 is the default.

## 7. The "no weights of your own" path

ML Kit GenAI over AICore and Gemini Nano: Prompt (including multimodal), Summarization, Proofreading, Rewriting, Image Description, Speech Recognition. Gemini Nano 4 is built on Gemma 4, with claims of up to 4× faster and up to 60% less battery.

The constraint is fundamental: **you cannot load your own weights**, availability is device-dependent, and separate Terms of Service apply.

## 8. Vendored reference skill

`litert` (MIT, from farmhutsoftwareteam/litert-skill) is vendored alongside this skill and goes deeper on the LiteRT stack itself: `references/npu-acceleration.md` (Qualcomm AI Engine Direct, MediaTek NeuroPilot, Google Tensor — AOT versus JIT), `gpu-acceleration.md`, `litert-lm.md`, `model-conversion.md`, `migration.md`.
