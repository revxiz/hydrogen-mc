package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.mc.HydrogenClient;
import dev.hydrogen.mc.gl.GpuTimerQuery;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Always-active CPU/GPU frame timing probe for 1.21.11. */
@Mixin(GameRenderer.class)
public abstract class GameRendererTimingMixin {
	@Inject(method = "renderLevel(Lnet/minecraft/client/DeltaTracker;)V", at = @At("HEAD"))
	private void hydrogen$timingBeginWorld(DeltaTracker delta, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h != null && h.enabled()) {
			GpuTimerQuery.begin(h.compat().backend().isGl());
		}
	}

	@Inject(method = "renderLevel(Lnet/minecraft/client/DeltaTracker;)V", at = @At("RETURN"))
	private void hydrogen$timingEndWorld(DeltaTracker delta, CallbackInfo ci) {
		GpuTimerQuery.end();
		HydrogenClient.lastGpuWorkNanos = GpuTimerQuery.lastGpuNanos();
	}

	@Inject(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("RETURN"))
	private void hydrogen$timingEndRender(DeltaTracker delta, boolean renderLevel, CallbackInfo ci) {
		HydrogenClient.renderDoneNanos = System.nanoTime();
	}
}
