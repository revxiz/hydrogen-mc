<div align="center">

<img src="mcshared/resources/assets/hydrogen/icon.png" width="112" alt="Hydrogen icon">

# Hydrogen

**A Minecraft performance mod that measures your machine instead of guessing.**

[![Fabric](https://img.shields.io/badge/Fabric-supported-dbd0b4?style=flat-square)](#download)
[![Quilt](https://img.shields.io/badge/Quilt-supported-9722ff?style=flat-square)](#download)
[![Forge](https://img.shields.io/badge/Forge-supported-e04e14?style=flat-square)](#download)
[![NeoForge](https://img.shields.io/badge/NeoForge-supported-f16436?style=flat-square)](#download)
<br>
[![Minecraft](https://img.shields.io/badge/Minecraft-1.20.1_to_26.3-62b47a?style=flat-square)](#download)
[![Version](https://img.shields.io/badge/release-1.3.0-38bdf8?style=flat-square)](#download)
[![Build](https://img.shields.io/github/actions/workflow/status/revxiz/hydrogen-mc/build.yml?branch=main&style=flat-square&label=build)](https://github.com/revxiz/hydrogen-mc/actions/workflows/build.yml)
[![Licence](https://img.shields.io/badge/licence-MIT-blue?style=flat-square)](LICENSE)

</div>

Most performance mods ship numbers someone picked on their own PC. Cap the frame
time at 16 ms, evict textures at 2 GB, cull anything past 64 blocks. Those
numbers are right for one machine.

Hydrogen ships none of them. It asks your OS what CPU you have, asks the driver
(or Linux DRM sysfs / 26.3 RenderPearl) what GPU and VRAM exist, asks the window
system (GLFW, or SDL3 from 26.3) what your monitor runs at, then watches your
game for five seconds and works out its own thresholds from what it saw. A 4K
60 Hz desktop and a 1080p 240 Hz laptop end up with different settings, and
nobody opens a config file.

It needs nothing else installed. No Fabric API, no Quilt Standard Libraries, no
config library.

## Download

Pick your loader and Minecraft version, put the jar in `mods/`, and that's it.

| Minecraft | Fabric | Quilt | Forge | NeoForge |
|---|:---:|:---:|:---:|:---:|
| **26.3** | [jar](dist/fabric/hydrogen-fabric-26.3-1.3.0.jar) | [jar](dist/quilt/hydrogen-quilt-26.3-1.3.0.jar) | [jar](dist/forge/hydrogen-forge-26.3-1.3.0.jar) | [jar](dist/neoforge/hydrogen-neoforge-26.3-1.3.0.jar) |
| **26.2** | [jar](dist/fabric/hydrogen-fabric-26.2-1.3.0.jar) | [jar](dist/quilt/hydrogen-quilt-26.2-1.3.0.jar) | [jar](dist/forge/hydrogen-forge-26.2-1.3.0.jar) | [jar](dist/neoforge/hydrogen-neoforge-26.2-1.3.0.jar) |
| **26.1 to 26.1.2** | [jar](dist/fabric/hydrogen-fabric-26.1-1.3.0.jar) | [jar](dist/quilt/hydrogen-quilt-26.1-1.3.0.jar) | [jar](dist/forge/hydrogen-forge-26.1-1.3.0.jar) ¹ | [jar](dist/neoforge/hydrogen-neoforge-26.1-1.3.0.jar) ¹ |
| **1.21.11** | [jar](dist/fabric/hydrogen-fabric-1.21.11-1.3.0.jar) | [jar](dist/quilt/hydrogen-quilt-1.21.11-1.3.0.jar) | [jar](dist/forge/hydrogen-forge-1.21.11-1.3.0.jar) | [jar](dist/neoforge/hydrogen-neoforge-1.21.11-1.3.0.jar) |
| **1.21 and 1.21.1** | [jar](dist/fabric/hydrogen-fabric-1.21.1-1.3.0.jar) | [jar](dist/quilt/hydrogen-quilt-1.21.1-1.3.0.jar) | [jar](dist/forge/hydrogen-forge-1.21.1-1.3.0.jar) ¹ | [jar](dist/neoforge/hydrogen-neoforge-1.21.1-1.3.0.jar) ¹ |
| **1.20 to 1.20.4** | [jar](dist/fabric/hydrogen-fabric-1.20.1-1.3.0.jar) | [jar](dist/quilt/hydrogen-quilt-1.20.1-1.3.0.jar) | [jar](dist/forge/hydrogen-forge-1.20.1-1.3.0.jar) ¹ | use the Forge jar ² |

¹ Forge and NeoForge jars are built for the exact patch release shown in the file
name (26.1.2, 1.21.1, 1.20.1), because those loaders run on Mojang's own names.
² NeoForge for 1.20.1 is Forge 47 under a new name and loads the Forge jar as is.

| Loader | Minimum version | Java |
|---|---|---|
| Fabric Loader | 0.16.0 (0.19.3 on 26.x; tested on 0.20.1) | 17 for 1.20, 21 for 1.21, 25 for 26.x |
| Quilt Loader | 0.26.0 (0.30.1 on 26.x; tested on 0.30.2) | same |
| Forge | 47.4 / 52.1 / 61.2 / 64.1 / 65.1 / 66.1 | same |
| NeoForge | 21.1 / 21.11 / 26.1.2 / 26.2 / 26.3 (stable) | same |

Hydrogen is primarily a client mod. Dynamic simulation distance, bit-exact biome
and trig fast paths, bounded NBT string deduplication, and the two opt-in
simulation throttles (distant passive mob AI and idle hoppers) also run on
dedicated servers.

## Spark Profiler Benchmarks

Measured on **Intel Core i5-10400 (6C/12T) · NVIDIA GeForce GT 1030 2 GB ·
2560×1440 @ 144 Hz fullscreen** using identical world copies, locked `2560×1440`
framebuffers, deterministic 30-second camera sweeps, and **Spark async-profiler
(4 ms interval)**.

| Scenario (2560×1440 Fullscreen) | Baseline FPS | Hydrogen 1.2.0 FPS | Baseline 1% Low | Hydrogen 1.2.0 1% Low | Spark Profiler Proof |
|---|---:|---:|---:|---:|---|
| **MC 1.20.1 Fabric** (OpenGL 3.2 · RD 16 · Default config) | 123.5 | **160.0 (+29.6%)** | 29.3 | **54.1 (+84.7%)** | `drawElements` -32.5%, MSPT p95 -25.9%, Heap -222 MB (-12.1%), Hydrogen CPU 0.97% |
| **MC 1.21.11 148-Mod Pack** (Sodium 0.8.12 + Iris + Lithium + FerriteCore + EntityCulling + MoreCulling + Dynamic FPS + ImmediatelyFast + Ixeris · RD 20 · 100% Native) | 168.3 | **179.9 (+6.9%)** | 71.1 | **111.7 (+57.0%)** | p95 frametime -48.3%, 0.1% low +86.3% (38.3→71.4 FPS), MSPT p95 -21.2%, G1 Young GCs -50%, Hydrogen CPU 0.04% |
| **MC 26.3 Heavy Base** (Vulkan RenderPearl · RD 16 · 100% Native) | 220.6 | **229.3 (+3.9%)** | 137.0 | **153.7 (+12.2%)** | `ModelPart.render` -59.0%, `FeatureRenderDispatcher.prepareFrame` -55.0%, `renderLevel` -42.9%, G1 Young GCs -40%, Hydrogen CPU 0.43% |
| **MC 26.3 High-RD** (Vulkan RenderPearl · RD 24 · DRS 70%+CAS) | 181.2 | **193.7 (+6.9%)** | 144.2 | **164.0 (+13.8%)** | p95 frametime -12.9%, `prepareFrame` -41.0%, Hydrogen CPU 0.19% |

![FPS and 1% Low Comparison](benchmarks/fps-and-lows.png)
![30-Second Frametime Stability](benchmarks/frametime-timeline.png)
![Spark Profiler CPU Breakdown](benchmarks/spark-cpu-breakdown.png)
![Native 1440p vs 70% DRS + FidelityFX CAS](benchmarks/cas-visual-comparison.png)

## What it actually does

### It scales the world with FidelityFX CAS, never the HUD

When the GPU falls behind or video memory fills up, Hydrogen renders the 3D
world into a smaller target (never below `drs.minScale=0.70`) and sharpens the
upscale with a single-pass **AMD FidelityFX CAS** shader before drawing your
HUD, text, crosshair and menus at full native resolution. CAS runs natively on
OpenGL 3.2 (`#version 150 core` on `1.20.x`/`1.21.1`), Blaze3D (`1.21.11`–`26.2`),
and RenderPearl Vulkan/OpenGL (`26.3`), bypasses at 100% scale, and falls back
automatically to linear blit if any driver rejects the shader.

Scaling pauses on its own while Fabulous graphics / Improved Transparency or an
Iris shader pack is active.

### It culls what you genuinely cannot see

- **Zero-allocation conservative wall occlusion:** A 3D Amanatides-Woo DDA voxel
  raymarcher backed by a chunk-cached voxel lookup (`ChunkCachedVoxel`) and
  separate primitive caches for AABB boxes and particle block cells skips
  entities, block entities (chests, signs, item frames) and particles strictly
  hidden behind full opaque cubes. Five points (center + 4 padded corners) must
  all be blocked before an object is culled, so peeking around corners never
  pops late.
- **Visual-preserving depth-2 leaf culling:** Culls interior leaf faces only
  when **both** the adjacent block and the next block beyond it are leaves (or
  opaque), guaranteeing two full overlapping leaf layers on every exterior
  canopy surface so dense trees stay dark and lush with zero sky bleed-through.
- **Sub-pixel & shadow culling:** Skips entities and block entities projecting
  below 1 physical DPI-scaled pixel, and skips distant entity ground shadows.
- **Adaptive particle budget & physics/ambient throttling:** Caps active
  particles adaptively during explosions or mob farms (dropping distant and
  behind-camera spawns first), skips collision sweeps for particles behind the
  camera, and thins distant ambient `animateTick` rolls.

### It keeps the render thread's cores to itself

At start-up Hydrogen asks the operating system to describe your CPU properly:
Windows through `GetLogicalProcessorInformationEx`, Linux through sysfs, macOS
through sysctl. The render thread gets dedicated physical cores inside one cache
domain (the V-Cache CCD on Ryzen X3D parts), and worker threads, the integrated
server, Sodium's builders and background mod threads are swept off them and
their hyperthread siblings. On macOS, roles map to Apple Silicon QoS classes.

### It boosts clocks when busy and cools down when idle

Your monitor sets the target (144 Hz = 6.94 ms, or an automatically chosen
refresh divisor if your hardware cannot sustain native refresh). Under load on
AC power, Hydrogen boosts the Windows power plan / Linux cpufreq governor (or
uses a lightweight C-state hint fallback without root) and restores everything
when calm — including crash recovery on the next launch.

When the window is minimized, unfocused or sitting on a static pause screen,
**IdleController** caps FPS, pauses background chunk meshing, releases any CPU
boost, and suppresses slowed idle frames (plus a 350 ms wake grace window) so
alt-tabbing never poisons calibration or DRS.

### It moves GC out of your way and trims RAM & server lag

- **Safe Collector-Aware GC Coordination:** Inspects the live garbage collector
  and JVM flags (`ZGC`, `Shenandoah`, `G1`, `Parallel`, `Serial`). Explicit
  collections only run when concurrent explicit GC is confirmed (ZGC, Shenandoah,
  or G1 with `-XX:+ExplicitGCInvokesConcurrent`) and are triggered from post-GC
  Old Gen occupancy rather than short-lived Eden churn. On stop-the-world
  collectors without concurrent explicit GC, Hydrogen automatically runs in
  reporting-only telemetry mode (zero forced STW freezes) and logs a clear guide.
- **Settled Calibration & Baseline Persistence:** Waits for JIT/resource warmup
  frametimes to stabilize before measuring your machine, runs an automatic
  post-warmup recalibration pass, and persists the best hardware-fingerprinted
  baseline in `config/hydrogen-baseline.properties`.
- **Bounded NBT String Deduplication:** A fixed 4096-slot lock-free direct-mapped
  `StringPool` canonicalizes repetitive short NBT keys (up to 48 chars) with
  zero unbounded growth.
- **Dynamic Simulation Distance:** Measures server MSPT on both integrated and
  dedicated servers and steps simulation distance down under sustained overload
  (5s sustain / 8s cooldown / 15s calm recovery) while leaving visual render
  distance and `options.txt` untouched.
- **Bit-Exact Biome & Trig Fast Paths:** Nearest-corner-first early-pruned
  Voronoi biome selection (verified bit-exact across 200,000 coordinates) and a
  64 KB quadrant-folded sine/cosine LUT.
- **Forward-Cone Chunk Ordering & Sound Pool Protection:** Builds terrain inside
  a 60° view cone first and protects player/hostile audio channels when the
  247-channel OpenAL pool crosses 75% fill.
- **Opt-in Distant Mob AI & Idle Hopper Throttling:** Disabled by default
  (`ai.throttle.enabled=false`, `hopper.throttle.enabled=false`) since they
  alter simulation ticks.

## Compatibility & Diagnostics

Hydrogen ships a proactive compatibility engine (`CompatRegistry` +
`HydrogenMixinPlugin`) covering **35+ mods** (Sodium, Embeddium, Rubidium,
VulkanMod, Iris, Oculus, OptiFine, Nvidium, Distant Horizons, ImmediatelyFast,
Fabrishot, EntityCulling, MoreCulling, CullLeaves, Sodium Extra, Polytone,
Dynamic FPS, FPS Reducer, FerriteCore, ModernFix, Lithium, Radium, Canary,
ServerCore, DynamicView, VMP, C2ME, Ixeris, Spark, BetterF3) plus target-class
bytecode guards and runtime circuit breakers.

Use **`/hydrogen`** (or **`/hy`**) in-game, or open the native **Config Screen** directly from **Mod Menu**:
- `/hydrogen config` — open the zero-dependency in-game configuration screen (also available via Mod Menu)
- `/hydrogen status` — live FPS, 1% low, pacing score, DRS/CAS, VRAM, CPU cores, GC, culling & MSPT
- `/hydrogen memory` — collector safety mode, post-GC Old Gen %, allocation rate (MB/s), and pause telemetry
- `/hydrogen stutters [clear]` — recent frame hitches with automatic root-cause attribution (GC, VRAM, server tick, DRS, world burst, render)
- `/hydrogen doctor` — automated JVM/GC/VRAM/calibration health diagnostics and tuning hints
- `/hydrogen compat` — detected mods, compatibility status and stepped-aside hooks
- `/hydrogen benchmark [reset]` — re-run settled calibration (add `reset` to clear the persisted baseline)
- `/hydrogen toggle <feature>` — live session toggle without modifying `hydrogen.properties`
- `/hydrogen reload` — hot-reload `config/hydrogen.properties`

A compact summary line also appears on the right side of the **F3** overlay
(toggle with `hud.f3.enabled=false` or `/hydrogen toggle hud`; enable a second
telemetry line with `hud.f3.detailed=true` or `/hydrogen toggle f3detail`).

See [CHANGELOG.md](CHANGELOG.md) for full release notes across all versions.

## Three things it deliberately does not do

1. **Flat lighting for GUI items:** Same shader runs either way; draw-call
   batching is already handled properly by ImmediatelyFast.
2. **Object pooling for `Vec3` / `SectionPos`:** Unsafe across uncontrolled
   mod/vanilla references and slower than escape analysis + young-gen bump
   allocation on modern JVMs.
3. **Naive lazy block-atlas / model loading:** Minecraft stitches block textures
   into a single GPU atlas; deferring block models causes mid-game mesh stalls
   and breaks Sodium, Iris and modded model loaders. Hydrogen uses driver VRAM
   eviction and bounded NBT string deduplication instead.

## Building

```bash
./gradlew :core:test -Ploader=none          # 69 unit tests, no game needed
./gradlew collectJars                       # every jar into build/dist
./gradlew collectJars -Ploader=fabric       # one loader
./gradlew collectJars -Pmc=26.3             # one Minecraft branch
./gradlew :neoforge-1.21.1:build            # one jar
./gradlew updateDist                        # refresh the jars in dist/<loader>/
```

You need JDK 25 to run Gradle (`JAVA_HOME=/usr/lib/jvm/java-25-openjdk`). Each
branch compiles with its own toolchain (17, 21 or 25). Every jar bundles zero
external libraries (~320 KB each).

## Licence

MIT. Do what you like with it.
