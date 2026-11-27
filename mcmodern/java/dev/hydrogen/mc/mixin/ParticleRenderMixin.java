package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.chunk.ConePriority;
import dev.hydrogen.core.hw.Tuning;
import dev.hydrogen.mc.WorldOcclusion;
import net.minecraft.client.particle.QuadParticleGroup;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Extends vanilla's frustum test in {@code QuadParticleGroup.extractRenderState}
 * on 1.21.11 through 26.x to also skip particles strictly hidden behind solid
 * walls with zero heap allocations.
 */
@Mixin(QuadParticleGroup.class)
public abstract class ParticleRenderMixin {
	@Redirect(
			method = "extractRenderState",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/culling/Frustum;pointInFrustum(DDD)Z"),
			require = 0)
	private boolean hydrogen$particleVisibility(Frustum frustum, double x, double y, double z) {
		if (!frustum.pointInFrustum(x, y, z)) {
			return false;
		}

		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return true;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.particleRenderCull() || !t.occlusionCull()) {
			return true;
		}

		ConePriority cam = h.cone();

		if (cam.distanceSqTo(x, y, z) < t.occlusionMinDistanceSq()) {
			return true;
		}

		if (WorldOcclusion.isPointOccluded(x, y, z, cam.camX(), cam.camY(), cam.camZ())) {
			h.particles().recordRenderCull();
			return false;
		}

		return true;
	}
}
