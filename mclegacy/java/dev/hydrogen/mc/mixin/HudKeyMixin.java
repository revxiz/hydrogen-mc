package dev.hydrogen.mc.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.Tuning;
import dev.hydrogen.mc.ClientBridge;
import dev.hydrogen.mc.HydrogenClient;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Optional hotkey toggle for the Hydrogen Mini-HUD on 1.20.1 and 1.21.1. */
@Mixin(KeyboardHandler.class)
public abstract class HudKeyMixin {
	@Inject(method = "keyPress(JIIII)V", at = @At("HEAD"))
	private void hydrogen$onKeyPress(long window, int key, int scancode, int action, int mods, CallbackInfo ci) {
		if (action != 1) {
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
			String pressed = InputConstants.getKey(key, scancode).getName();

			if (("key.keyboard." + bind).equals(pressed)) {
				HydrogenClient.toggleMiniHud(mc, true);
			}
		} catch (Throwable ignored) {
		}
	}
}
