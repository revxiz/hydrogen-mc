# Modrinth listing copy

Everything below is ready to paste. Section 1 is the project settings, section 2
is the page body, section 3 is the changelog for the **1.3.0** upload.

---

## 1. Project settings

**Name**

```
Hydrogen
```

**Summary** (Modrinth caps this at 256 characters)

```
Zero-dependency performance mod that measures your CPU, GPU, monitor and frame times at runtime. Auto-tunes core pinning, clocks, GC, VRAM, DRS+FidelityFX CAS, wall/leaf/shadow culling, idle throttling & dynamic sim distance. Fabric/Quilt/Forge/NeoForge.
```

**Categories:** Optimization, Utility

**Loaders:** Fabric, Quilt, Forge, NeoForge

**Client/server:** Client required, server optional (dynamic simulation distance, math fast paths, NBT dedup & opt-in AI/hopper throttles work server side)

**Licence:** MIT

**Links**

- Source: `https://github.com/revxiz/hydrogen-mc`
- Issues: `https://github.com/revxiz/hydrogen-mc/issues`
- Discord: `https://discord.gg/nVuMHUxvp8`

**Files to upload** (23 jars in `dist/<loader>/`)

| File | Loaders | Game versions |
|---|---|---|
| `hydrogen-fabric-1.20.1-1.3.0.jar` | Fabric | 1.20 to 1.20.4 |
| `hydrogen-quilt-1.20.1-1.3.0.jar` | Quilt | 1.20 to 1.20.4 |
| `hydrogen-forge-1.20.1-1.3.0.jar` | Forge, NeoForge | 1.20.1 |
| `hydrogen-fabric-1.21.1-1.3.0.jar` | Fabric | 1.21, 1.21.1 |
| `hydrogen-quilt-1.21.1-1.3.0.jar` | Quilt | 1.21, 1.21.1 |
| `hydrogen-forge-1.21.1-1.3.0.jar` | Forge | 1.21.1 |
| `hydrogen-neoforge-1.21.1-1.3.0.jar` | NeoForge | 1.21.1 |
| `hydrogen-<loader>-1.21.11-1.3.0.jar` | Fabric, Quilt, Forge, NeoForge | 1.21.11 |
| `hydrogen-fabric-26.1-1.3.0.jar` | Fabric | 26.1, 26.1.1, 26.1.2 |
| `hydrogen-quilt-26.1-1.3.0.jar` | Quilt | 26.1, 26.1.1, 26.1.2 |
| `hydrogen-forge-26.1-1.3.0.jar` | Forge | 26.1.2 |
| `hydrogen-neoforge-26.1-1.3.0.jar` | NeoForge | 26.1.2 |
| `hydrogen-<loader>-26.2-1.3.0.jar` | Fabric, Quilt, Forge, NeoForge | 26.2 |
| `hydrogen-<loader>-26.3-1.3.0.jar` | Fabric, Quilt, Forge, NeoForge (stable) | 26.3 |

---

## 2. Page body

Use the `README.md` or Modrinth listing copy with the 4 benchmark charts in `benchmarks/` (`https://raw.githubusercontent.com/revxiz/hydrogen-mc/main/benchmarks/...`).

---

## 3. Changelog for version 1.3.0

```
Hydrogen 1.3.0 — Black-Screen & G1 GC Freeze Fixes, Settled Calibration, Native Config UI & Stutter Diagnostics
Supported: Minecraft 1.20–1.20.4, 1.21–1.21.1, 1.21.11, 26.1–26.1.2, 26.2, and 26.3 on Fabric, Quilt, Forge & NeoForge. Still zero external dependencies.

Critical Fixes:
- Fixed 3D world black screen (HUD still visible) across both OpenGL 3.2 (saved/unbound GL33 sampler objects on texture unit 0 that conflicted with Sodium, preserved GL_COLOR_WRITEMASK & GL_READ_FRAMEBUFFER, routed state through GlStateManager) and Blaze3D/RenderPearl (added .withCull(false) on CAS pipeline, explicit Reverse-Z/standard depth+color clear, same-frame TRACY_BLIT fallback, 4-frame deferred target retirement, post-effect pausing, GameRenderer.resize safeguard, and safe Sodium/Vulkan DRS guards).
- Fixed ~230 ms G1 stop-the-world GC freezes: never calls System.gc() on G1/Parallel/Serial/Unknown unless -XX:+ExplicitGCInvokesConcurrent is active (enters reporting-only mode with a clear warning), defaults gc.enabled=auto, triggers from post-GC Old Gen occupancy instead of Eden churn, and logs pause duration + worstPauseMs for every Hydrogen-triggered collection.
- Fixed cold-start calibration: waits for frametimes to settle into a low-variance window, runs an automatic post-warmup recalibration pass, and persists the best hardware-fingerprinted baseline in config/hydrogen-baseline.properties (resettable via UI or /hydrogen benchmark reset).

New Features:
- Native zero-dependency in-game Config Screen accessible via Mod Menu (Fabric/Quilt, safely optional) and /hydrogen config (all loaders), organized into 5 tabs with tooltips, live telemetry, reset controls, and live saving to config/hydrogen.properties.
- Zero-allocation StutterTracker attributing frame hitches (GC_PAUSE, DRS_TRANSITION, VRAM_PRESSURE, SERVER_TICK, WORLD_BURST, RENDER_SPIKE) plus /hydrogen stutters, /hydrogen memory, and /hydrogen doctor.
- 1% low FPS, frame pacing score, spike-resilient DRS (drs.spikeGuard), Old Gen + allocation rate telemetry, and opt-in detailed 2nd F3 line (hud.f3.detailed).
```

See `CHANGELOG.md` for earlier releases (`1.2.0`, `1.1.0`, `1.0.0`).
