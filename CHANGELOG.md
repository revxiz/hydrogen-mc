# Changelog

All notable changes to **Hydrogen** are documented in this file.

---

## [1.3.0] - 2026-12-02

### Critical Bug Fixes

- **Fixed Black 3D World Screen During Gameplay (HUD Still Visible):**
  - **OpenGL 3.2 (`1.20.1`–`1.21.1`) `CasUpscaler` & `RenderScaler`:**
    - Saved and unbound OpenGL 3.3 / `GL_ARB_sampler_objects` sampler objects on texture unit 0 (`glBindSampler(0, 0)`) before the CAS pass. Sodium binds mipmapped sampler objects to unit 0; sampling a non-mipmapped DRS `TextureTarget` made the texture incomplete and rendered pure `(0, 0, 0, 1)` black while 2D HUD passes reset sampler state and kept drawing normally.
    - Saved and restored `GL_COLOR_WRITEMASK` and `GL_READ_FRAMEBUFFER`, disabled scissor test during fallback blits, routed state transitions through `GlStateManager` to stay synchronized with Minecraft's GL state shadow cache, paused DRS during active post-effects, guarded against aliased/zero-sized targets, and added NaN guards in the CAS fragment shader.
  - **Blaze3D / RenderPearl (`1.21.11`–`26.3`) `ModernRenderBridge` & `RenderScaler`:**
    - Added `.withCull(false)` to the fullscreen CAS `RenderPipeline` (Blaze3D defaults to back-face culling enabled).
    - Added same-frame fallback to `TRACY_BLIT` whenever the CAS pass fails so a shader failure never discards the rendered world frame.
    - Added explicit color + depth clearing on the offscreen DRS target before world rendering (using Reverse-Z depth `0.0D` + `Vector4f` on `26.2`/`26.3`, and standard Z depth `1.0D` on `1.21.11`/`26.1`).
    - Honored `compat.disableDrsOnVulkan=true` on 26.3 RenderPearl Vulkan and deferred destroying replaced DRS targets by 4 frames (`RETIRE_FRAMES = 4`) to prevent in-flight GPU/Vulkan use-after-free and `FrameBufferCache` invalidation.
    - Paused DRS automatically while post-processing effects are active (`currentPostEffect()` on `1.21.11`–`26.2`; `getAppliedPostEffects()`/`getRequestedPostEffects()` on `26.3` where `hud3DTarget` pairs native depth with scaled color).
    - Added `drs.allowWithSodium=auto` (defaults to `false` on Blaze3D/RenderPearl with Sodium to avoid swapping `mainRenderTarget` out from under Sodium's render passes; `true` on legacy OpenGL).
    - Added `GameRenderer.resize(II)V` `@Inject(HEAD)` safeguard (`RenderScaler.ensureRestored`) across all six branches so window resizes never resize the temporary DRS buffer instead of the real `mainRenderTarget`.
- **Fixed ~230 ms Stop-the-World GC Freezes on G1 (`gc.enabled`):**
  - Added dedicated `GcPolicy` collector & HotSpot JVM flag inspection (`ZGC`, `SHENANDOAH`, `G1`, `PARALLEL`, `SERIAL`, `UNKNOWN`, plus `-XX:+DisableExplicitGC` and `-XX:+ExplicitGCInvokesConcurrent`).
  - Hydrogen now **never** calls `System.gc()` on G1, Parallel, Serial, or unknown collectors unless `-XX:+ExplicitGCInvokesConcurrent` is explicitly active. Otherwise it enters safe reporting-only mode and logs a clear startup warning explaining why explicit GC was disabled and which JVM flag enables it.
  - Changed `gc.enabled` default from `true` to `auto` (only enables explicit GC when a concurrent explicit GC is confirmed).
  - Switched GC trigger evaluation from total heap occupancy (dominated by short-lived Eden allocations) to **post-GC Old Gen occupancy** via `MemoryPoolMXBean.getCollectionUsage()` and JMX `memoryUsageAfterGc`.
  - Logged the measured pause duration, reclaimed MB, and Old Gen before/after occupancy for every Hydrogen-triggered collection, feeding directly into `worstPauseMs` and a 50 ms STW session safety breaker.
- **Fixed Cold-Start Calibration Poisoning:**
  - Added a `SETTLING` phase in `Calibrator` that waits until a 60-frame sliding window stabilizes (`CV <= calibration.settleCv` and no steep downward JIT warm-up slope, bounded by `calibration.maxSettleSeconds=15.0`) before capturing the baseline.
  - Added a one-shot automatic post-warmup recalibration pass after `calibration.recalibrateAfterSeconds=45.0` of active in-world play, adopting the warmed baseline when frametimes improve.
  - Added atomic hardware-fingerprinted baseline persistence (`config/hydrogen-baseline.properties` via `BaselineStore`) so subsequent sessions immediately benefit from the best measured warm baseline, with `/hydrogen benchmark reset` and a UI button to clear and recalibrate fresh.
- **Additional Bug Fixes:**
  - Fixed `FastTrig.sin(double)` / `cos(double)` to match vanilla `Mth` `(long)` truncation before `& 65535L` on large inputs, and made `FastTrigMixin` respect the master `enabled` + `fastTrig` toggles.
  - Protected critical vanilla texture namespaces (`environment/`, `effect/`, `colormap/`, `font/`, `misc/`) from VRAM texture eviction.

### New Features

- **Native In-Game Configuration Screen & Mod Menu Integration:**
  - Added a zero-dependency native Minecraft `Screen` (`AbstractHydrogenConfigScreen` + per-version `HydrogenConfigScreen` across 1.20.1–26.3), accessible from **Mod Menu** (guarded `modmenu` entrypoint on Fabric and Quilt; zero runtime dependency if absent) and via **`/hydrogen config`** on every loader.
  - Organized settings into 5 clear tabs (**Rendering**, **GC & Memory**, **Calibration**, **CPU & Sim**, **Diagnostics**) with plain-English hover descriptions, tooltips showing keys/defaults/live derived values, numeric step/edit controls, context actions (Run Calibration, Reset Saved Baseline, Clear Stutter History, Reload), Reset Tab, two-click Reset All, and live saving to `config/hydrogen.properties`.
- **Zero-Allocation Stutter & Hitch Attribution (`StutterTracker`):**
  - Records frame hitches exceeding the adaptive stutter threshold in a fixed ring buffer and automatically attributes each hitch to its likely cause (`GC_PAUSE`, `DRS_TRANSITION`, `VRAM_PRESSURE`, `SERVER_TICK`, `WORLD_BURST`, or `RENDER_SPIKE`).
  - Optional hitch logger (`diagnostics.stutterLog.enabled`) and new `/hydrogen stutters [clear]` command.
- **1% Low FPS, Frame Pacing Score & Spike-Resilient DRS:**
  - Added `avgFps()`, `onePercentLowFps()`, and `pacingScore()` to `FrameStats` and live status/UI telemetry.
  - Added `drs.spikeGuard=true` to `ResolutionController` so isolated GC pauses or single-frame spikes no longer cause sudden DRS resolution drops when median frametime is within budget.
- **Expanded Telemetry, Diagnostics & Optional 2-Line F3 Overlay:**
  - Added live allocation rate (MB/s) and Old Gen usage tracking to `GcCoordinator` / `GcStats`.
  - Added **`/hydrogen memory`**, **`/hydrogen stutters [clear]`**, **`/hydrogen doctor`** (automated JVM/GC/VRAM/DRS health advisor), **`/hydrogen config`**, and **`/hydrogen benchmark reset`**.
  - Added opt-in detailed second F3 telemetry line (`hud.f3.detailed=false`, `/hydrogen toggle f3detail`) showing 1% low FPS, pacing score, hitch count, Old Gen %, and allocation rate.

---

## [1.2.0] - 2026-10-04

### Highlights
- Added AMD FidelityFX CAS sharpening pass for Dynamic Resolution Scaling across OpenGL 3.2 (`1.20.x`–`1.21.1`), Blaze3D (`1.21.11`–`26.2`), and RenderPearl (`26.3`).
- Added zero-allocation conservative 3D DDA wall occlusion culling (`OcclusionCache` + `ChunkCachedVoxel`) for entities, block entities, and particles.
- Added visual-preserving depth-2 interior leaf culling, adaptive particle budgeting, distant entity shadow culling, and ambient `animateTick` throttling.
- Added `IdleController` (FPS cap + chunk mesh pause + boost release when minimized, unfocused, or paused).
- Added dynamic simulation distance scaling under sustained server MSPT overload without modifying visual render distance or `options.txt`.
- Added bit-exact early-pruned Voronoi biome lookup, quadrant-folded trig LUT, and bounded 4096-slot lock-free NBT string deduplication.
- Added proactive self-healing Compatibility Engine (`CompatRegistry` + `HydrogenMixinPlugin` + runtime circuit breakers) covering 35+ mods.
- Added client-side `/hydrogen` (`/hy`) commands and right-hand F3 summary line.
- Added Minecraft `26.3` (SDL3 + RenderPearl `DeviceInfo`) and stable NeoForge `26.3` support, plus Linux DRM sysfs VRAM fallback.

---

## [1.1.0] - 2026-08-18

### Highlights
- Expanded multi-version and multi-loader architecture covering Minecraft `1.20.1` through `26.2` across Fabric, Quilt, Forge, and NeoForge with zero external dependencies.
- Introduced native OS CPU topology discovery (Windows, Linux, macOS), dedicated render-thread core pinning, worker thread sweeping, and AC power-profile boost with crash recovery.
- Added initial dynamic resolution scaling, VRAM pressure monitoring/eviction, forward-cone chunk ordering, and OpenAL sound pool protection.

---

## [1.0.0] - 2026-06-01

### Highlights
- Initial release of Hydrogen: hardware-measured frametime budgeting, runtime calibration, and zero-dependency client optimization core.
