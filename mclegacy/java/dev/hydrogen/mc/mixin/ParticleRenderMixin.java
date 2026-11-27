package dev.hydrogen.mc.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.chunk.ConePriority;
import dev.hydrogen.core.hw.Tuning;
import dev.hydrogen.mc.WorldOcclusion;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips rendering quad particles behind the camera or hidden behind solid walls
 * on 1.20.1 and 1.21.1 (vanilla did not add frustum checks to particles until 1.21.9).
 */
@Mixin(SingleQuadParticle.class)
public abstract class ParticleRenderMixin {
	@Inject(
			method = "render(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/client/Camera;F)V",
			at = @At("HEAD"),
			cancellable = true)
	private void hydrogen$cullHiddenParticle(VertexConsumer buffer, Camera camera, float partialTick, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.particleRenderCull()) {
			return;
		}

		ParticleAccessor p = (ParticleAccessor) this;
		double x = p.hydrogen$x();
		double y = p.hydrogen$y();
		double z = p.hydrogen$z();
		ConePriority cam = h.cone();

		if (cam.behindCamera(x, y, z) && cam.distanceSqTo(x, y, z) > 4.0D) {
			h.particles().recordRenderCull();
			ci.cancel();
			return;
		}

		Vec3 camPos = camera.getPosition();

		if (t.occlusionCull() && WorldOcclusion.isPointOccluded(x, y, z, camPos.x, camPos.y, camPos.z)) {
			h.particles().recordRenderCull();
			ci.cancel();
		}
	}
}
