package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.Tuning;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Appends a single concise Hydrogen status line to the right F3 panel on 1.20.1 and 1.21.1. */
@Mixin(DebugScreenOverlay.class)
public abstract class DebugOverlayMixin {
	@Inject(method = "getSystemInformation", at = @At("RETURN"))
	private void hydrogen$appendDebugLine(CallbackInfoReturnable<List<String>> cir) {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return;
		}

		Tuning t = h.tuning();

		if (!t.f3Overlay()) {
			return;
		}

		List<String> lines = cir.getReturnValue();

		if (lines != null) {
			lines.add("");
			lines.add(h.f3Summary());

			if (t.f3Detailed()) {
				lines.add(h.f3DetailedSummary());
			}
		}
	}
}
