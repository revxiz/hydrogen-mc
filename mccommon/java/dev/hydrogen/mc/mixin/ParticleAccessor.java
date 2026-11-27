package dev.hydrogen.mc.mixin;

import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Direct zero-allocation read of Particle coordinates across all supported versions. */
@Mixin(Particle.class)
public interface ParticleAccessor {
	@Accessor("x")
	double hydrogen$x();

	@Accessor("y")
	double hydrogen$y();

	@Accessor("z")
	double hydrogen$z();
}
