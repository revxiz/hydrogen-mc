package dev.hydrogen.mc.mixin;

import com.mojang.brigadier.CommandDispatcher;
import dev.hydrogen.mc.HydrogenCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Registers {@code /hydrogen} and {@code /hy} directly in the client Brigadier
 * dispatcher (for tab completion and syntax highlighting) and intercepts both
 * normal chat commands and clickable unattended commands on 1.21.11 and 26.x.
 */
@Mixin(value = ClientPacketListener.class, priority = 900)
public abstract class ClientCommandMixin {
	@Shadow
	private CommandDispatcher<ClientSuggestionProvider> commands;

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

	@Inject(method = "sendUnattendedCommand(Ljava/lang/String;Lnet/minecraft/client/gui/screens/Screen;)V", at = @At("HEAD"), cancellable = true)
	private void hydrogen$handleUnattendedClientCommand(String command, Screen screen, CallbackInfo ci) {
		if (HydrogenCommands.tryHandle(Minecraft.getInstance(), command)) {
			ci.cancel();
		}
	}
}
