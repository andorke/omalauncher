# SoC Landscape and NPU Access (2025–2026)

Verified July 2026. ⚠️ marks unconfirmed items.

## 1. The shift of the past year

NPU access stopped being a vendor-only affair. LiteRT became the single public interface to Qualcomm, MediaTek, Samsung and (in beta) Google Tensor accelerators:

| Date | Event |
|---|---|
| 24 Nov 2025 | Qualcomm accelerator in LiteRT |
| 08 Dec 2025 | MediaTek accelerator |
| 28 Jan 2026 | Declared production-ready |
| 23 Apr 2026 | GA, plus Google Tensor beta |

Source: developers.google.com/edge/litert/next/npu.

## 2. Silicon

### Snapdragon 8 Elite Gen 5 (24 Sep 2025)

Oryon 3rd generation, 2×4.74 + 6×3.62 GHz. Hexagon NPU: 12 scalar + 8 vector + 1 accelerator, precisions INT2/INT4/INT8/INT16/FP8/FP16 plus mixed, NPU performance +37%. Memory LPDDR5X up to 5300 MHz, up to 24 GB.

Caution: **Qualcomm publishes neither TOPS, nor bus width, nor peak bandwidth in GB/s.** The name "Adreno 840" does not appear in Qualcomm press material — it does appear in llama.cpp's `docs/backend/OPENCL.md` as the GPU for 8 Elite Gen 5, which is corroboration from a second source rather than a vendor statement.

Related parts: **Snapdragon 8 Gen 5** is a separate SKU (SM8845, 26 Nov 2025, NPU +46%, LPDDR5X up to 4800 MHz) whose launch material carries the official "sliced architecture" GPU wording. **8 Elite Gen 5 for Galaxy** (25 Feb 2026) ships in Galaxy S26 Ultra. 8 Elite Gen 6 is rumour only.

### MediaTek Dimensity 9500 (22 Sep 2025, TSMC N3P)

The block is named **NPU 990**, not APU. Claims: ×2 token generation speed, −56% peak power, support for **BitNet 1.58-bit**, 128K context. LPDDR5X at 10667 Mbps. Dimensity 9600 is rumour.

### Google Tensor G5 (20 Aug 2025, Pixel 10)

Google publishes neither process node, nor TOPS, nor bandwidth. ⚠️ Sources disagree on N3E versus N3P.

### Samsung Exynos 2600 (19 Dec 2025)

SF2 2nm GAA, Armv9.3 **with SME2**, NPU +113% on generative workloads, and explicitly claimed ExecuTorch support. Ships in Galaxy S26 outside the US.

## 3. What each vendor actually exposes

| Vendor | Status | Details |
|---|---|---|
| **Qualcomm** | Fully open | QAIRT SDK (AI Engine Direct), latest **2.48.0.260626** (26 Jun 2026), free download behind a MyAccount login, no NDA. Skel/stub libraries come **from the SDK**, not the system image — the app sets `ADSP_LIBRARY_PATH=.../lib/hexagon-vNN/unsigned`. HTP mapping: **v73 → 8 Elite, v81 → 8 Elite Gen 5**. Plus AI Hub Workbench (free cloud compilation and profiling on real devices) and Genie/GenieX v0.3.1 under BSD-3 |
| **MediaTek** | Split | The NeuroPilot SDK itself is closed (request via neuropilot@mediatek.com), **but the NeuroPilot accelerator inside LiteRT is public** and covers Dimensity 7300…9500, AOT and on-device |
| **Google Tensor** | Newly open, by application | Tensor ML SDK left the Experimental Access Program and reached **Beta on 19 May 2026**; G5/Pixel 10 only, **AOT only, no JIT**. Before that, running your own weights on the Pixel TPU was simply impossible |
| **Samsung** | Open | Exynos AI LiteCore through LiteRT CompiledModel, AOT and on-device, Exynos 2500/2600, no NDA |

## 4. Memory — the real ceiling

- **LPDDR6 (JESD209-6) was published 9–10 July 2025**: two sub-channels × 12 DQ = a 24-bit channel, 10 667–14 400 MT/s. **It is not in retail devices as of July 2026** — SK hynix announced mass production for 2H 2026. Every 2026 flagship is LPDDR5X.
- Arithmetic on a 64-bit bus (Android vendors do not publish bus width officially): 8533 MT/s → 68.3 GB/s; 9600 → 76.8 GB/s; 10667 (Dimensity 9500) → 85.3 GB/s.
- RAM: typically **12 GB**, 16 GB in top configurations, 24 GB only on gaming devices. 32 GB does not exist in this segment.
- Why bandwidth and not compute: decode is autoregressive, so every token reads all active weights while performing very little arithmetic. `tokens/s ≈ effective_bandwidth / bytes_per_pass`, and real throughput lands at 50–70% of the theoretical figure.

**Independent confirmation**: arXiv 2607.05475 (July 2026), "Is Your NPU Ready for LLMs?" — NPUs win on compute-heavy prefill, while on memory-bound decode the CPU is often faster because NPUs demand large fixed-shape tensors. The spread between frameworks reaches **10×**, and up to 40% of energy is lost to scheduling.

## 5. Practical consequences

- Choosing a phone for testing means choosing a memory bandwidth, not a TOPS number. A device with a faster NPU and the same LPDDR5X will not generate tokens faster.
- Any "N× faster on NPU" claim must state whether it measures prefill or decode, and at what prompt length.
- Vendor SDK versions move faster than the engines that consume them (see the ExecuTorch reference for what happens when QNN SDK and runtime versions drift apart).
