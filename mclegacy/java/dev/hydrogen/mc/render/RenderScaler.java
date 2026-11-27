package dev.hydrogen.mc.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import dev.hydrogen.core.HLog;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.mc.ClientBridge;
import dev.hydrogen.mc.compat.IrisCompat;
import dev.hydrogen.mc.mixin.MainTargetAccessor;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Decoupled dynamic resolution scaling on the OpenGL render target path,
 * optionally followed by a single-pass FidelityFX CAS sharpening upscale.
 */
public final class RenderScaler {
	private static TextureTarget target;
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

	/** Called immediately before the world is drawn. */
	public static void begin(Minecraft mc, Hydrogen h) {
		ensureRestored(mc);

		if (broken || !h.enabled() || !h.compat().allowFramebufferScaling()) {
			h.setCasActive(false);
			return;
		}

		double scale = h.resolution().scale();

		if (scale >= 0.999D) {
			h.setCasActive(false);
			return;
		}

		if (ClientBridge.fabulous(mc)) {
			h.setCasActive(false);
			HLog.once("drs-fabulous", "Hydrogen: resolution scaling pauses while Fabulous graphics is on");
			return;
		}

		if (IrisCompat.shadersActive()) {
			h.setCasActive(false);
			HLog.once("drs-iris", "Hydrogen: resolution scaling pauses while an Iris shader pack is active");
			return;
		}

		try {
			MainTargetAccessor access = (MainTargetAccessor) mc;
			RenderTarget main = access.hydrogen$mainTarget();
			real = main;
			int w = Math.max(1, (int) Math.round(main.width * scale));
			int hgt = Math.max(1, (int) Math.round(main.height * scale));

			if (target == null || targetWidth != w || targetHeight != hgt) {
				if (target != null) {
					target.destroyBuffers();
				}

				target = new TextureTarget(w, hgt, true, Minecraft.ON_OSX);
				target.setFilterMode(GL11.GL_LINEAR);
				targetWidth = w;
				targetHeight = hgt;
			}

			access.hydrogen$setMainTarget(target);
			target.setClearColor(0.0F, 0.0F, 0.0F, 1.0F);
			target.clear(Minecraft.ON_OSX);
			target.bindWrite(true);
			redirecting = true;
			HLog.once("drs-active", "Hydrogen: resolution scaling engaged, world drawn at " + w + "x" + hgt);
		} catch (Throwable t) {
			fail(mc, h, t);
		}
	}

	/** Called immediately after the world is drawn. */
	public static void end(Minecraft mc, Hydrogen h) {
		if (!redirecting) {
			return;
		}

		redirecting = false;

		try {
			((MainTargetAccessor) mc).hydrogen$setMainTarget(real);
			target.unbindWrite();

			float sharpness = h.cas().sharpnessFor(h.resolution().scale());
			boolean usedCas = sharpness > 0.01F
					&& h.config().bool("drs.linearUpscale")
					&& CasUpscaler.upscale(target, real, sharpness, h);
			h.setCasActive(usedCas);

			if (!usedCas) {
				GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
				GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, real.frameBufferId);
				GlStateManager._glBlitFrameBuffer(
						0, 0, targetWidth, targetHeight,
						0, 0, real.width, real.height,
						GL11.GL_COLOR_BUFFER_BIT,
						h.config().bool("drs.linearUpscale") ? GL11.GL_LINEAR : GL11.GL_NEAREST);
				real.bindWrite(true);
			}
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
			((MainTargetAccessor) mc).hydrogen$setMainTarget(real);
			real.bindWrite(true);
		} catch (Throwable ignored) {
		}
	}

	private static void fail(Minecraft mc, Hydrogen h, Throwable t) {
		broken = true;
		redirecting = false;
		h.setCasActive(false);
		restoreReal(mc);
		h.compat().tripBreaker(Feature.DRS, "RenderScaler.legacy", t);
	}

	public static void dispose() {
		CasUpscaler.dispose();

		if (target != null) {
			try {
				target.destroyBuffers();
			} catch (Throwable ignored) {
			}

			target = null;
		}
	}
}
