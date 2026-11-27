package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.chunk.ConePriority;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.cull.ParticleBudget;
import dev.hydrogen.mc.ClientBridge;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adaptive particle budget gate on {@code ParticleEngine.add(Particle)}.
 *
 * Below 65% of the live budget nothing is touched. Under explosions, water
 * streams or heavy mob farms, behind-camera and distant spawns are shed first
 * so frame times stay smooth while foreground visuals stay crisp.
 */
@Mixin(ParticleEngine.class)
public abstract class ParticleBudgetMixin {
	@Unique
	private int hydrogen$cachedCount;

	@Unique
	private long hydrogen$lastCountMs;

	@Inject(method = "add(Lnet/minecraft/client/particle/Particle;)V", at = @At("HEAD"), cancellable = true)
	private void hydrogen$gateParticleSpawn(Particle particle, CallbackInfo ci) {
		if (particle == null) {
			return;
		}

		Hydrogen h = Hydrogen.get();

		if (h == null || !h.enabled() || !h.compat().allowed(Feature.PARTICLE_BUDGET)) {
			return;
		}

		try {
			long now = dev.hydrogen.mc.HydrogenClient.frameClockMs;

			if (now - hydrogen$lastCountMs >= 50L) {
				hydrogen$lastCountMs = now;
				hydrogen$cachedCount = ClientBridge.activeParticleCount((ParticleEngine) (Object) this);
				h.particles().recordObservedCount(hydrogen$cachedCount);
			}

			ParticleAccessor p = (ParticleAccessor) particle;
			ConePriority cam = h.cone();
			double x = p.hydrogen$x();
			double y = p.hydrogen$y();
			double z = p.hydrogen$z();
			double distSq = cam.distanceSqTo(x, y, z);
			boolean behind = cam.behindCamera(x, y, z);

			ParticleBudget budget = h.particles();

			if (budget.shouldDropSpawn(hydrogen$cachedCount, distSq, behind)) {
				ci.cancel();
				return;
			}

			hydrogen$cachedCount++;
		} catch (Throwable t) {
			h.compat().tripBreaker(Feature.PARTICLE_BUDGET, "ParticleBudgetMixin.add", t);
		}
	}
}
