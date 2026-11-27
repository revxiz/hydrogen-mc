# Modrinth listing copy

Everything below is ready to paste. Section 1 is the project settings, section 2
is the page body, section 3 is the changelog for the **1.2.0** upload.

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
| `hydrogen-fabric-1.20.1-1.2.0.jar` | Fabric | 1.20 to 1.20.4 |
| `hydrogen-quilt-1.20.1-1.2.0.jar` | Quilt | 1.20 to 1.20.4 |
| `hydrogen-forge-1.20.1-1.2.0.jar` | Forge, NeoForge | 1.20.1 |
| `hydrogen-fabric-1.21.1-1.2.0.jar` | Fabric | 1.21, 1.21.1 |
| `hydrogen-quilt-1.21.1-1.2.0.jar` | Quilt | 1.21, 1.21.1 |
| `hydrogen-forge-1.21.1-1.2.0.jar` | Forge | 1.21.1 |
| `hydrogen-neoforge-1.21.1-1.2.0.jar` | NeoForge | 1.21.1 |
| `hydrogen-<loader>-1.21.11-1.2.0.jar` | Fabric, Quilt, Forge, NeoForge | 1.21.11 |
| `hydrogen-fabric-26.1-1.2.0.jar` | Fabric | 26.1, 26.1.1, 26.1.2 |
| `hydrogen-quilt-26.1-1.2.0.jar` | Quilt | 26.1, 26.1.1, 26.1.2 |
| `hydrogen-forge-26.1-1.2.0.jar` | Forge | 26.1.2 |
| `hydrogen-neoforge-26.1-1.2.0.jar` | NeoForge | 26.1.2 |
| `hydrogen-<loader>-26.2-1.2.0.jar` | Fabric, Quilt, Forge, NeoForge | 26.2 |
| `hydrogen-<loader>-26.3-1.2.0.jar` | Fabric, Quilt, Forge, NeoForge (stable) | 26.3 |

---

## 2. Page body

Use the `README.md` or Modrinth listing copy with the 4 benchmark charts in `benchmarks/` (`https://raw.githubusercontent.com/revxiz/hydrogen-mc/main/benchmarks/...`).

---

## 3. Changelog for version 1.2.0

```
Hydrogen 1.2.0 — Visual-Preserving GPU Sharpening, Smart Culling, Proactive Compatibility & Diagnostics
Supported: Minecraft 1.20–1.20.4, 1.21–1.21.1, 1.21.11, 26.1–26.1.2, 26.2, and 26.3 on Fabric, Quilt, Forge & NeoForge (including stable NeoForge 26.3). Still zero external dependencies.

New:
- AMD FidelityFX CAS sharpening pass for Dynamic Resolution Scaling across OpenGL 3.2 (1.20.x–1.21.1), Blaze3D (1.21.11–26.2), and RenderPearl Vulkan/OpenGL (26.3). Restores crisp block edges while keeping the HUD at full native resolution, bypasses at 100% scale, and falls back to linear blit on unsupported drivers.
- Blaze3D / RenderPearl DRS is now enabled by default after live hardware verification across OpenGL, Blaze3D + Sodium 0.8.12, and 26.3 Vulkan.
- Zero-allocation conservative wall occlusion culling (OcclusionCache + ChunkCachedVoxel) for entities, block entities (chests, signs, item frames) and block-cell-cached particles hidden behind solid walls.
- Visual-preserving depth-2 interior leaf culling: always keeps 2 full outer leaf layers so forests stay thick and dark with zero sky bleed-through while culling deep interior leaf faces.
- Idle & unfocused throttling: caps FPS when minimized, unfocused or paused, pauses background chunk meshing on minimize or extended unfocus, releases CPU boost immediately, and suppresses idle frames so they never skew calibration or DRS.
- Adaptive particle budget & render culling, distant entity shadow culling, and ambient block animateTick throttling.
- Dynamic simulation distance (singleplayer & dedicated server): smoothly tightens simulation distance under sustained MSPT overload without touching visual render distance or options.txt, then relaxes once calm.
- Bit-exact early-pruned Voronoi biome lookup, 64 KB quadrant-folded sine/cosine LUT, bounded lock-free 4096-slot NBT string deduplication, and proactive async GC on world/dimension transitions.
- Proactive self-healing Compatibility Engine (CompatRegistry + HydrogenMixinPlugin + runtime circuit breakers) covering 35+ mods (Sodium/Embeddium, Iris/Oculus, VulkanMod, OptiFine, Nvidium, Distant Horizons, ImmediatelyFast, EntityCulling, MoreCulling, Polytone, Dynamic FPS, FerriteCore, ModernFix, Lithium/Radium, ServerCore, C2ME, Ixeris, Spark, BetterF3).
- In-game /hydrogen (and /hy) command suite (status, compat, benchmark, toggle, reload) plus a compact right-hand F3 debug line — zero command-library dependencies.
- 26.3 RenderPearl DeviceInfo GPU/Vulkan detection and Linux DRM sysfs VRAM fallback.

Updated:
- Updated mod icon to the hexagonal Hydrogen crystal logo.
- Updated loader/build targets across every branch: Fabric Loader 0.20.1, Quilt Loader 0.30.2, Forge 47.4.29 / 52.1.21 / 61.2.5 / 64.1.6 / 65.1.6 / 66.1.9, NeoForge 21.1.268 / 21.11.48 / 26.1.2.130 / 26.2.0.95 / 26.3.0.118 (stable).
- ThreadSweeper now also exempts Spark, async-profiler, SDL, Vulkan/Mesa driver threads, and Ixeris event threads from worker affinity sweeping.

Verified with Spark Profiler (2560x1440 fullscreen, i5-10400 + GT 1030 2GB):
- MC 1.20.1 Fabric (OpenGL 3.2, default config): +29.6% avg FPS (123.5 -> 160.0), +84.7% 1% low FPS (29.3 -> 54.1), -32.5% OpenGL drawElements, -25.9% server MSPT p95, -222 MB heap used.
- MC 1.21.11 148-Mod Pack (on top of Sodium 0.8.12 + Iris + Lithium + FerriteCore + EntityCulling + MoreCulling + Polytone + Dynamic FPS + ImmediatelyFast + Ixeris): +6.9% avg FPS, +57.0% 1% low FPS (71.1 -> 111.7), +86.3% 0.1% low FPS, -48.3% p95 frametime, -21.2% MSPT p95, -50% G1 Young GCs, 0.04% CPU overhead, zero crashes and zero mixin warnings.
- MC 26.3 Heavy Base (Vulkan, 100% native scale): +12.2% 1% low FPS, -59.0% ModelPart.render CPU, -55.0% FeatureRenderDispatcher.prepareFrame CPU, -42.9% renderLevel CPU, -40% G1 Young GCs, 0.43% CPU overhead.
```
