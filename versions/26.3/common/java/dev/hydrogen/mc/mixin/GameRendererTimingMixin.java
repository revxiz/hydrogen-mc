package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.mc.HydrogenClient;
import dev.hydrogen.mc.gl.GpuTimerQuery;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Always-active CPU/GPU frame timing probe for 26.3 (RenderPearl OpenGL & Vulkan).
 * Non-blocking GL timer queries automatically no-op when Vulkan is active,
 * leaving clean render-thread CPU work vs. swap-wait classification.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererTimingMixin {
	@Inject(method = "renderLevel()V", at = @At("HEAD"))
	private void hydrogen$timingBeginWorld(CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h != null && h.enabled()) {
			GpuTimerQuery.begin(h.compat().backend().isGl());
		}
	}

	@Inject(method = "renderLevel()V", at = @At("RETURN"))
	private void hydrogen$timingEndWorld(CallbackInfo ci) {
		GpuTimerQuery.end();
		HydrogenClient.lastGpuWorkNanos = GpuTimerQuery.lastGpuNanos();
	}

	@Inject(method = "render()V", at = @At("RETURN"))
	private void hydrogen$timingEndRender(CallbackInfo ci) {
		HydrogenClient.renderDoneNanos = System.nanoTime();
	}
}
