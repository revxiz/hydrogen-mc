package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.Tuning;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips costly multi-block VoxelShape shadow extraction for distant entities on
 * 1.21.11 through 26.x using the precomputed {@code state.distanceToCameraSq}.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityShadowCullMixin {
	@Inject(method = "extractShadow", at = @At("HEAD"), cancellable = true)
	private void hydrogen$cullDistantShadow(EntityRenderState state, Minecraft mc, Level level, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h == null || state == null) {
			return;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.shadowCull()) {
			return;
		}

		if (state.distanceToCameraSq > t.shadowMaxDistanceSq()) {
			h.recordShadowCull();
			ci.cancel();
		}
	}
}
