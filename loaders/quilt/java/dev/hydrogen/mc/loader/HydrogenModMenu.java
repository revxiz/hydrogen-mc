package dev.hydrogen.mc.loader;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import dev.hydrogen.mc.ui.HydrogenConfigScreen;

/**
 * Optional Mod Menu integration entrypoint for Quilt.
 *
 * Only instantiated when Mod Menu queries the {@code modmenu} entrypoint on the
 * client, keeping zero hard dependency on Mod Menu or QSL.
 */
public final class HydrogenModMenu implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return HydrogenConfigScreen::new;
	}
}
