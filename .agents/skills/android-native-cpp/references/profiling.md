# Profiling Native Code on Android

Verified July 2026 against developer.android.com/ndk, AOSP `system/extras/simpleperf` and perfetto.dev.

## 1. Which tool for which question

| Question | Tool |
|---|---|
| Where is CPU time going inside my `.so`? | simpleperf |
| Same, without instrumenting the app, on Android 15+ | Perfetto `linux.perf` (`traced_perf`) |
| Why does native memory keep growing? | Perfetto heapprofd |
| How much memory does the process actually hold, by category? | `dumpsys meminfo` |
| Are JNI references leaking? | `dumpsys meminfo -d`, field `.IndirectRef` |

## 2. simpleperf

Ships inside the NDK (`simpleperf/`) and in AOSP (`system/extras/simpleperf/scripts/`).

### Access requirements

| Case | Requirement |
|---|---|
| Debuggable app | any Android version |
| Release app, Android Q+ | `<profileable android:shell="true" />` in the manifest |
| Release app, Android O+ | `wrap.sh` |
| Python scripts | Android N+ |
| Java code profiling | Android P+ (ART interpreter supports DWARF unwinding); on M–O only C++ and fully compiled Java |
| Any app, any version | root |

### Commands

`simpleperf record`: `-e <event>`, `-f <Hz>`, `-c <period>`, `-g` (DWARF call graph), `--call-graph fp|dwarf[,size]`, `--duration <sec>`, `-p <pid>`, `--app <package>`, `-t <tid>`, `--cpu`, `-o`, `--trace-offcpu`, `--add-counter`.

`simpleperf report`: `--sort` (comm, pid, tid, dso, symbol), `-g`, `--symfs <path>`, `-i`, `--full-callgraph`. Useful slices straight from the docs: `--sort dso` (which library), `--dsos library.so --sort symbol` (which function inside it), `--sort tid,comm` (which thread), `--tids <tid> --sort dso`.

`simpleperf report-sample --protobuf --show-callchain` is the path to flame graphs and external tooling. Other subcommands: `stat`, `list`, `debug-unwind`.

### Scripts

`app_profiler.py` (`-p <package>`, `-a <Activity>`, `-r "<record options>"`, `-lib <dir with unstripped .so>`), `report.py`, `report_html.py`, `inferno` (flame graphs), `pprof_proto_generator.py`, `binary_cache_builder.py`, `api_profiler.py`, `run_simpleperf_without_usb_charging`.

Symbols come from `-lib` or `--symfs binary_cache`; Java deobfuscation via `--proguard-mapping-file`. For Unity: enable Development Build and set Stripping Level to Disabled.

## 3. Perfetto heapprofd (native heap)

- *"heapprofd requires Android 10 or higher."* Does not work on x86/x86_64, including Cuttlefish.
- On userdebug builds: all apps and most system services. On **user** builds: only apps marked `debuggable` or `profileable` (`<profileable android:shell="true"/>`).
- Java allocations need Android 12+ and the config `heaps: "com.android.art"`.

```bash
tools/heap_profile -n com.example.app -i 4096 -d 30000
```

Flags: `-n/--name`, `-p/--pids`, `-i/--interval` (**default 4096 bytes**), `-d/--duration`, `-c/--continuous-dump <ms>`, `--heaps`, `--all-heaps`, `--shmem-size`, `--block-client`, `--block-client-timeout`, `--dump-at-max`, `--idle-allocations`, `--print-config`, `-o`, `--simpleperf`, `--preload-library` (host only).

`HeapprofdConfig` fields: `sampling_interval_bytes`, `shmem_size_bytes`, `block_client`, `continuous_dump_config { dump_interval_ms }`, `heaps`.

Two behaviours worth knowing:
- **Startup profiling**: giving a process *name* (not a PID) starts profiling at zygote specialization and sets `from_startup: true` in the `ProfilePacket`. Runtime profiling only kicks in a few hundred ms after the next allocation, so a burst right after the request can be missed.
- **One session per process**: later sessions get `rejected_concurrent: true`. Reset with `adb shell killall perfetto`.

In the UI there are four tracks: Unreleased/Total malloc size and Unreleased/Total malloc count. Docs recommend putting `libart.so` into "Hide regex" and enabling "Left Heavy" when profiling apps.

SQL tables: `heap_profile_allocation`, `stack_profile_callsite`, `stack_profile_frame`, `stack_profile_mapping`, `stack_profile_symbol`. Symbolize with `traceconv bundle`.

## 4. Perfetto `linux.perf` / traced_perf (CPU sampling)

- Recording instructions specify **Android 15+**.
- The app must be profileable or debuggable in the manifest, *"or you must be on a debuggable build of the android OS"*.

```bash
python3 tools/cpu_profile -n com.android.example -f 100
```

Keep the frequency **below 200 Hz per CPU** — non-native stacks are expensive to unwind. Config:

```protobuf
data_sources { config {
  name: "linux.perf"
  perf_event_config {
    timebase { counter: SW_CPU_CLOCK  frequency: 100  timestamp_clock: PERF_CLOCK_MONOTONIC }
    callstack_sampling { scope { target_cmdline: "com.android.settings" }  kernel_frames: true }
  } } }
```

`target_pid` works instead of `target_cmdline`. The timebase also accepts `HW_CPU_CYCLES`, `HW_INSTRUCTIONS`, a `period` instead of `frequency`, and tracepoints such as `sched/sched_waking`.

Key property: *"The unwinding happens outside of the process, without any need for instrumentation or injected libraries."* Output is `raw-trace` (open in ui.perfetto.dev) plus `profile.*.pb` in pprof format; symbolize with `traceconv bundle`.

⚠️ Properties like `heapprofd.enable` / `traced_perf.enable` were **not** found in current Perfetto docs — do not put them in scripts without checking.

## 5. `dumpsys meminfo`

```bash
adb shell dumpsys meminfo [-d] <package|pid>
```

Everything is in kilobytes and is a point-in-time snapshot.

- **Native Heap** — RAM from `malloc()`/`new`, separate from the Dalvik heap. Columns: `Pss Total`, `Private Dirty`, `Private Clean`, `Swapped Dirty`, `Heap Size`, `Heap Alloc`, `Heap Free`.
- **Unknown** — pages the system could not classify, *"mostly native allocations"*.
- `-d` adds Dalvik Details, where **`.IndirectRef`** is the JNI-relevant field: *"ART indirect reference tables; can reduce by limiting JNI references"*. Growth there is a direct signal of a global-reference leak.

### What does not show up where you expect

⚠️ The following was not re-verified against primary sources during the research pass — check before quoting, though it matches how mmap accounting works:

- A memory-mapped file (a model, a large asset) appears as **file-backed clean pages** in Private/Shared Clean, not in Native Heap. This is why a process "using 300 MB" can have a 2 GB file mapped.
- `/proc/<pid>/smaps_rollup` and `/proc/<pid>/status` (`VmRSS`, `VmHWM`) are more precise than PSS accounting.
- GPU and DSP buffers go through dmabuf and are invisible to Java-level APIs — use `dmabuf_dump`.
- PSS divides shared pages proportionally, USS counts only private ones, RSS counts everything resident.

## 6. Practical notes

- ART heap limits (`android:largeHeap`, `getMemoryClass()`, `dalvik.vm.heapgrowthlimit`) **do not apply to native memory**. A native allocation failure will not surface as `OutOfMemoryError` — the process gets killed by lmkd instead.
- `dumpsys gfxinfo` measures UI jank only; it says nothing about native compute.
- When comparing runs, watch the spread between repetitions, not just the mean — a growing spread usually means thermal throttling rather than noise.
