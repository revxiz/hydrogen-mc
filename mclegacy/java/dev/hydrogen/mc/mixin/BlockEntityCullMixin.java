package dev.hydrogen.mc.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.Tuning;
import dev.hydrogen.mc.WorldOcclusion;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sub-pixel and conservative wall-occlusion culling for block entity renderers
 * on 1.20.1 and 1.21.1. Renderers that draw past their own block (beacon beams,
 * structure outlines, end gateways) report {@code shouldRenderOffScreen} and
 * are never culled here.
 */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityCullMixin {
	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void hydrogen$cullBlockEntity(BlockEntity entity, float partialTick, PoseStack pose,
			MultiBufferSource buffers, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.blockEntityCull() || (!t.subPixel() && !t.occlusionCull())) {
			return;
		}

		BlockEntityRenderDispatcher self = (BlockEntityRenderDispatcher) (Object) this;
		Camera camera = self.camera;

		if (camera == null) {
			return;
		}

		Vec3 cam = camera.getPosition();
		BlockPos pos = entity.getBlockPos();
		double dx = pos.getX() + 0.5D - cam.x;
		double dy = pos.getY() + 0.5D - cam.y;
		double dz = pos.getZ() + 0.5D - cam.z;

		boolean subPixel = t.subPixel() && h.culler().shouldCullSq(1.0D, dx * dx + dy * dy + dz * dz);
		boolean occluded = !subPixel && t.occlusionCull()
				&& WorldOcclusion.isBlockEntityOccluded(pos, cam.x, cam.y, cam.z);

		if (!subPixel && !occluded) {
			return;
		}

		BlockEntityRenderer<BlockEntity> renderer = self.getRenderer(entity);

		if (renderer != null && !renderer.shouldRenderOffScreen(entity)) {
			ci.cancel();
		}
	}
}
