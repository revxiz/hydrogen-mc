package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.hw.Tuning;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Appends Hydrogen's compact status summary to the right-side F3 panel on 26.3. */
@Mixin(DebugScreenOverlay.class)
public abstract class DebugOverlayMixin {
	@Inject(method = "extractLines", at = @At("HEAD"))
	private void hydrogen$appendDebugLine(GuiGraphicsExtractor graphics, List<String> lines, boolean leftSide, int width,
			CallbackInfo ci) {
		if (leftSide || lines == null) {
			return;
		}

		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return;
		}

		Tuning t = h.tuning();

		if (!t.f3Overlay()) {
			return;
		}

		try {
			lines.add("");
			lines.add(h.f3Summary());

			if (t.f3Detailed()) {
				lines.add(h.f3DetailedSummary());
			}
		} catch (UnsupportedOperationException ignored) {
		}
	}
}
