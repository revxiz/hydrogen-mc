package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.mc.HydrogenClient;
import dev.hydrogen.mc.ui.MiniHudRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Renders Hydrogen's toggleable corner Mini-HUD on 26.2 (auto-hides under F3). */
@Mixin(Hud.class)
public abstract class MiniHudMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	private boolean isHidden;

	@Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V", at = @At("TAIL"))
	private void hydrogen$renderMiniHud(GuiGraphicsExtractor graphics, DeltaTracker delta, CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h == null || minecraft == null || isHidden || !HydrogenClient.inWorld(minecraft)
				|| minecraft.getDebugOverlay().showDebugScreen()) {
			return;
		}

		MiniHudRenderer.render(graphics, minecraft, h);
	}
}
