package dev.hydrogen.mc.mixin;

import com.mojang.brigadier.CommandDispatcher;
import dev.hydrogen.mc.HydrogenCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Registers {@code /hydrogen} and {@code /hy} directly in the client Brigadier
 * dispatcher (for tab completion and syntax highlighting) and intercepts both
 * normal and unsigned/clickable command submission on 1.20.1 and 1.21.1.
 */
@Mixin(value = ClientPacketListener.class, priority = 900)
public abstract class ClientCommandMixin {
	@Shadow
	private CommandDispatcher<SharedSuggestionProvider> commands;

	@Inject(method = "handleLogin(Lnet/minecraft/network/protocol/game/ClientboundLoginPacket;)V", at = @At("RETURN"))
	private void hydrogen$registerOnLogin(ClientboundLoginPacket packet, CallbackInfo ci) {
		try {
			HydrogenCommands.registerNodes(this.commands);
		} catch (Throwable ignored) {
		}
	}

	@Inject(method = "handleCommands(Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket;)V", at = @At("RETURN"))
	private void hydrogen$registerOnCommandTree(ClientboundCommandsPacket packet, CallbackInfo ci) {
		try {
			HydrogenCommands.registerNodes(this.commands);
		} catch (Throwable ignored) {
		}
	}

	@Inject(method = "sendCommand(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true)
	private void hydrogen$handleClientCommand(String command, CallbackInfo ci) {
		if (HydrogenCommands.tryHandle(Minecraft.getInstance(), command)) {
			ci.cancel();
		}
	}

	@Inject(method = "sendUnsignedCommand(Ljava/lang/String;)Z", at = @At("HEAD"), cancellable = true)
	private void hydrogen$handleUnsignedClientCommand(String command, CallbackInfoReturnable<Boolean> cir) {
		if (HydrogenCommands.tryHandle(Minecraft.getInstance(), command)) {
			cir.setReturnValue(true);
		}
	}
}
