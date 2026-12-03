package dev.hydrogen.mc.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.hydrogen.core.HLog;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.compat.RenderBackend;
import dev.hydrogen.mc.ClientBridge;
import dev.hydrogen.mc.compat.IrisCompat;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Decoupled dynamic resolution scaling on the Blaze3D / RenderPearl path used
 * by 1.21.9+ and 26.x, with optional single-pass FidelityFX CAS sharpening.
 *
 * Hardened against black-screen regressions:
 * <ul>
 *   <li>Honors {@code compat.disableDrsOnVulkan} on RenderPearl Vulkan.</li>
 *   <li>Honors {@code drs.allowWithSodium} (auto-pauses on Blaze3D/RenderPearl
 *       with Sodium to avoid FBO/viewport conflicts unless explicitly enabled).</li>
 *   <li>Pauses cleanly when post-effects or improved transparency are active so
 *       full-resolution auxiliary targets never mismatch the scaled main target.</li>
 *   <li>Explicitly clears the scaled target (including Reverse-Z depth on 26.2+).</li>
 *   <li>Defers destroying retired targets by 4 frames so multi-frame-in-flight
 *       GPU queues and cached FBOs never encounter use-after-free.</li>
 *   <li>Guards against {@code real == target} aliasing and restores {@code real}
 *       before any window/GameRenderer resize.</li>
 * </ul>
 */
public final class RenderScaler {
	private static final int RETIRE_FRAMES = 4;

	private static final class RetiredTarget {
		final RenderTarget target;
		int framesLeft;

		RetiredTarget(RenderTarget target, int framesLeft) {
			this.target = target;
			this.framesLeft = framesLeft;
		}
	}

	private static final List<RetiredTarget> RETIRED = new ArrayList<>(4);

	private static RenderTarget target;
	private static RenderTarget real;
	private static int targetWidth;
	private static int targetHeight;
	private static boolean redirecting;
	private static boolean broken;

	private RenderScaler() {
	}

	public static boolean active() {
		return redirecting;
	}

	/** The target the world should draw into right now, used by hooks that cache it. */
	public static RenderTarget currentMain(RenderTarget fallback) {
		return redirecting && target != null ? target : fallback;
	}

	public static void begin(Minecraft mc, Hydrogen h) {
		ensureRestored(mc);
		drainRetired(false);

		if (broken || !h.enabled() || h.compat().vulkanMod() || !h.compat().allowed(Feature.DRS)) {
			h.setCasActive(false);
			return;
		}

		if (h.compat().backend() == RenderBackend.VULKAN && h.config().bool("compat.disableDrsOnVulkan")) {
			h.setCasActive(false);
			HLog.once("drs-vulkan",
					"Hydrogen: resolution scaling paused on Vulkan (compat.disableDrsOnVulkan=true)");
			return;
		}

		if (h.compat().sodium() && !h.config().boolAuto("drs.allowWithSodium", false)) {
			h.setCasActive(false);
			HLog.once("drs-sodium-modern",
					"Hydrogen: resolution scaling paused alongside Sodium on Blaze3D/RenderPearl to prevent "
							+ "framebuffer/viewport mismatches (set drs.allowWithSodium=true to override)");
			return;
		}

		double scale = h.resolution().scale();

		if (scale >= 0.999D) {
			h.setCasActive(false);
			return;
		}

		if (!h.config().bool("drs.allowNewBlaze3d")) {
			h.setCasActive(false);
			HLog.once("drs-modern",
					"Hydrogen: viewport scaling disabled by drs.allowNewBlaze3d=false in config/hydrogen.properties");
			return;
		}

		if (ClientBridge.fabulous(mc)) {
			h.setCasActive(false);
			HLog.once("drs-fabulous", "Hydrogen: resolution scaling pauses while improved transparency is on");
			return;
		}

		if (!ModernRenderBridge.canScaleWorld(mc)) {
			h.setCasActive(false);
			return;
		}

		if (IrisCompat.shadersActive()) {
			h.setCasActive(false);
			HLog.once("drs-iris", "Hydrogen: resolution scaling pauses while an Iris shader pack is active");
			return;
		}

		try {
			RenderTarget main = ModernRenderBridge.mainTarget(mc);

			if (main == null || main == target || main.width <= 0 || main.height <= 0) {
				h.setCasActive(false);
				return;
			}

			real = main;
			int w = Math.max(1, (int) Math.round(main.width * scale));
			int hgt = Math.max(1, (int) Math.round(main.height * scale));

			if (w >= main.width && hgt >= main.height) {
				h.setCasActive(false);
				return;
			}

			if (target == null || targetWidth != w || targetHeight != hgt) {
				if (target != null) {
					RETIRED.add(new RetiredTarget(target, RETIRE_FRAMES));
				}

				target = ModernRenderBridge.createTarget("hydrogen_world", w, hgt);
				targetWidth = w;
				targetHeight = hgt;
			}

			ModernRenderBridge.clearTarget(target);
			ModernRenderBridge.setMainTarget(mc, target);
			redirecting = true;
			HLog.once("drs-active", "Hydrogen: resolution scaling engaged, world drawn at " + w + "x" + hgt);
		} catch (Throwable t) {
			fail(mc, h, t);
		}
	}

	public static void end(Minecraft mc, Hydrogen h) {
		if (!redirecting) {
			return;
		}

		redirecting = false;

		try {
			ModernRenderBridge.setMainTarget(mc, real);
			boolean linear = h.config().bool("drs.linearUpscale");
			boolean wantCas = linear && h.cas().enabled()
					&& h.compat().allowed(Feature.CAS_SHARPENING)
					&& h.cas().sharpnessFor(h.resolution().scale()) > 0.01F;
			boolean usedCas = ModernRenderBridge.upscale(target, real, linear, wantCas, h);
			h.setCasActive(usedCas);
		} catch (Throwable t) {
			fail(mc, h, t);
		}
	}

	public static void ensureRestored(Minecraft mc) {
		if (redirecting) {
			redirecting = false;
			restoreReal(mc);
		}
	}

	private static void restoreReal(Minecraft mc) {
		if (real == null) {
			return;
		}

		try {
			ModernRenderBridge.setMainTarget(mc, real);
		} catch (Throwable ignored) {
		}
	}

	private static void drainRetired(boolean immediate) {
		if (RETIRED.isEmpty()) {
			return;
		}

		Iterator<RetiredTarget> it = RETIRED.iterator();

		while (it.hasNext()) {
			RetiredTarget r = it.next();

			if (immediate || --r.framesLeft <= 0) {
				try {
					r.target.destroyBuffers();
				} catch (Throwable ignored) {
				}

				it.remove();
			}
		}
	}

	private static void fail(Minecraft mc, Hydrogen h, Throwable t) {
		broken = true;
		redirecting = false;
		h.setCasActive(false);
		restoreReal(mc);
		h.compat().tripBreaker(Feature.DRS, "RenderScaler.modern", t);
	}

	public static void dispose() {
		drainRetired(true);

		if (target != null) {
			try {
				target.destroyBuffers();
			} catch (Throwable ignored) {
			}

			target = null;
		}
	}
}
