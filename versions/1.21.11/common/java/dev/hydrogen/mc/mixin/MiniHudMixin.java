package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.mc.HydrogenClient;
import dev.hydrogen.mc.ui.MiniHudRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Renders Hydrogen's toggleable corner Mini-HUD on 1.21.11 (auto-hides under F3). */
@Mixin(Gui.class)
public abstract class MiniHudMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V", at = @At("TAIL"))
	private void hydrogen$renderMiniHud(GuiGraphics graphics, DeltaTracker delta, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h == null || minecraft == null || !HydrogenClient.inWorld(minecraft)
				|| minecraft.options.hideGui || minecraft.getDebugOverlay().showDebugScreen()) {
			return;
		}

		MiniHudRenderer.render(graphics, minecraft, h);
	}
}
