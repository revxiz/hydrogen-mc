package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.Tuning;
import dev.hydrogen.mc.WorldOcclusion;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Sub-pixel and conservative wall-occlusion culling for block entity renderers
 * on 1.21.11 and 26.x. Renderers that override {@code shouldRender} (such as
 * beacons and end gateways) keep their own visibility logic intact.
 */
@Mixin(BlockEntityRenderer.class)
public interface BlockEntityCullMixin {
	@Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
	private void hydrogen$cullBlockEntity(BlockEntity entity, Vec3 cameraPos,
			CallbackInfoReturnable<Boolean> cir) {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.blockEntityCull() || (!t.subPixel() && !t.occlusionCull())) {
			return;
		}

		BlockPos pos = entity.getBlockPos();

		if (t.subPixel()) {
			double dx = pos.getX() + 0.5D - cameraPos.x;
			double dy = pos.getY() + 0.5D - cameraPos.y;
			double dz = pos.getZ() + 0.5D - cameraPos.z;

			if (h.culler().shouldCullSq(1.0D, dx * dx + dy * dy + dz * dz)) {
				cir.setReturnValue(false);
				return;
			}
		}

		if (t.occlusionCull() && WorldOcclusion.isBlockEntityOccluded(pos, cameraPos.x, cameraPos.y, cameraPos.z)) {
			cir.setReturnValue(false);
		}
	}
}
