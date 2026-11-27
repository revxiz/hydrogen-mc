package dev.hydrogen.mc.mixin;

import dev.hydrogen.mc.HydrogenCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts {@code /hydrogen} and {@code /hy} commands client-side before any
 * packet is transmitted. Identical signature across 1.20.1 through 26.x.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientCommandMixin {
	@Inject(method = "sendCommand(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true)
	private void hydrogen$handleClientCommand(String command, CallbackInfo ci) {
		if (HydrogenCommands.tryHandle(Minecraft.getInstance(), command)) {
			ci.cancel();
		}
	}
}
