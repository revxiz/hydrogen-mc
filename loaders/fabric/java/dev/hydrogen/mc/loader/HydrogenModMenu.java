package dev.hydrogen.mc.loader;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import dev.hydrogen.mc.ui.HydrogenConfigScreen;

/**
 * Optional Mod Menu integration entrypoint for Fabric.
 *
 * Fabric Loader only loads this class when Mod Menu explicitly queries the
 * {@code modmenu} entrypoint on the client, so Hydrogen runs cleanly with zero
 * hard dependency when Mod Menu is absent or on dedicated servers.
 */
public final class HydrogenModMenu implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return HydrogenConfigScreen::new;
	}
}
