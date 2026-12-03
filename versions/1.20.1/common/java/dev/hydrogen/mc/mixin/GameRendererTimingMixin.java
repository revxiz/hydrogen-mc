package dev.hydrogen.mc.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.mc.HydrogenClient;
import dev.hydrogen.mc.gl.GpuTimerQuery;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Always-active CPU/GPU frame timing probe for 1.20.1.
 * Separate from {@link GameRendererDrsMixin} so bottleneck detection remains
 * active even when DRS is disabled or stepped aside by Mod-Conflict Auto-Guard.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererTimingMixin {
	@Inject(method = "renderLevel(FJLcom/mojang/blaze3d/vertex/PoseStack;)V", at = @At("HEAD"))
	private void hydrogen$timingBeginWorld(float partialTick, long finishNano, PoseStack pose, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h != null && h.enabled()) {
			GpuTimerQuery.begin(h.compat().backend().isGl());
		}
	}

	@Inject(method = "renderLevel(FJLcom/mojang/blaze3d/vertex/PoseStack;)V", at = @At("RETURN"))
	private void hydrogen$timingEndWorld(float partialTick, long finishNano, PoseStack pose, CallbackInfo ci) {
		GpuTimerQuery.end();
		HydrogenClient.lastGpuWorkNanos = GpuTimerQuery.lastGpuNanos();
	}

	@Inject(method = "render(FJZ)V", at = @At("RETURN"))
	private void hydrogen$timingEndRender(float partialTick, long nanoTime, boolean renderLevel, CallbackInfo ci) {
		HydrogenClient.renderDoneNanos = System.nanoTime();
	}
}
