package dev.hydrogen.mc.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.Tuning;
import dev.hydrogen.mc.ClientBridge;
import dev.hydrogen.mc.HydrogenClient;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Optional hotkey toggle for the Hydrogen Mini-HUD on 1.21.11 through 26.3.
 * Uses {@link InputConstants#getKey(KeyEvent)} so key names work identically
 * across both GLFW (1.21.11-26.2) and SDL3 (26.3).
 */
@Mixin(KeyboardHandler.class)
public abstract class HudKeyMixin {
	@Inject(method = "keyPress(JILnet/minecraft/client/input/KeyEvent;)V", at = @At("HEAD"))
	private void hydrogen$onKeyPress(long window, int action, KeyEvent event, CallbackInfo ci) {
		if (action != 1 || event == null) {
			return;
		}

		Hydrogen h = Hydrogen.get();

		if (h == null || !h.enabled()) {
			return;
		}

		Tuning t = h.tuning();
		String bind = t.miniHudKeybind();

		if (bind == null || bind.isEmpty() || "none".equals(bind)) {
			return;
		}

		Minecraft mc = Minecraft.getInstance();

		if (mc == null || !HydrogenClient.inWorld(mc) || ClientBridge.screenOpen(mc)) {
			return;
		}

		try {
			String pressed = InputConstants.getKey(event).getName();

			if (("key.keyboard." + bind).equals(pressed)) {
				HydrogenClient.toggleMiniHud(mc, true);
			}
		} catch (Throwable ignored) {
		}
	}
}
