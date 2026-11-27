package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.cpu.ThreadRole;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/**
 * Places the server thread, measures wall-clock server tick duration (MSPT),
 * and applies dynamic simulation distance on dedicated servers (while
 * {@link DynamicSimDistanceMixin} applies it on integrated servers).
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
	@Unique
	private long hydrogen$tickStart;

	@Unique
	private int hydrogen$dedicatedBaseSim = -1;

	@Unique
	private int hydrogen$dedicatedLastCap = -1;

	@Inject(method = "runServer", at = @At("HEAD"))
	private void hydrogen$bindServerThread(CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h != null && h.enabled()) {
			h.bindCurrentThread(ThreadRole.SERVER);
		}
	}

	@Inject(method = "tickServer(Ljava/util/function/BooleanSupplier;)V", at = @At("HEAD"))
	private void hydrogen$tickBegin(BooleanSupplier haveTime, CallbackInfo ci) {
		hydrogen$tickStart = System.nanoTime();
	}

	@Inject(method = "tickServer(Ljava/util/function/BooleanSupplier;)V", at = @At("RETURN"))
	private void hydrogen$tickEnd(BooleanSupplier haveTime, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h == null || !h.enabled() || hydrogen$tickStart == 0L) {
			return;
		}

		long tickNs = System.nanoTime() - hydrogen$tickStart;
		MinecraftServer self = (MinecraftServer) (Object) this;
		PlayerList players = self.getPlayerList();

		if (players == null) {
			return;
		}

		int liveDist = players.getSimulationDistance();

		if (self.isDedicatedServer()) {
			if (hydrogen$dedicatedBaseSim < 0 || (hydrogen$dedicatedLastCap >= 0 && liveDist != hydrogen$dedicatedLastCap)) {
				hydrogen$dedicatedBaseSim = liveDist;
			}

			h.onServerTick(tickNs, hydrogen$dedicatedBaseSim);

			if (h.compat().allowed(Feature.DYNAMIC_SIM_DISTANCE)) {
				int target = Math.max(2, h.simulation().effectiveDistance(hydrogen$dedicatedBaseSim));

				if (target != liveDist) {
					players.setSimulationDistance(target);
					hydrogen$dedicatedLastCap = target;
				}
			}
		} else {
			int observed = h.simulation().lastConfiguredDistance();
			h.onServerTick(tickNs, observed > 0 ? observed : liveDist);
		}
	}

	@Inject(method = "stopServer", at = @At("HEAD"))
	private void hydrogen$resetSimOnStop(CallbackInfo ci) {
		hydrogen$dedicatedBaseSim = -1;
		hydrogen$dedicatedLastCap = -1;
		Hydrogen h = Hydrogen.get();

		if (h != null) {
			h.simulation().reset();
		}
	}
}
