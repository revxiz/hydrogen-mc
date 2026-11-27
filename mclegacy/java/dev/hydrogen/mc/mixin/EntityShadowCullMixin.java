package dev.hydrogen.mc.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.Tuning;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelReader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips costly multi-block VoxelShape shadow projection for distant entities on
 * 1.20.1 and 1.21.1 where faint ground shadows are visually imperceptible.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityShadowCullMixin {
	@Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true)
	private static void hydrogen$cullDistantShadow(PoseStack pose, MultiBufferSource buffers, Entity entity,
			float opacity, float partialTick, LevelReader level, float radius, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h == null || entity == null) {
			return;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.shadowCull()) {
			return;
		}

		if (h.cone().distanceSqTo(entity.getX(), entity.getY(), entity.getZ()) > t.shadowMaxDistanceSq()) {
			h.recordShadowCull();
			ci.cancel();
		}
	}
}
