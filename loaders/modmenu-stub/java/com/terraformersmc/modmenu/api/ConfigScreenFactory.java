package com.terraformersmc.modmenu.api;

import net.minecraft.client.gui.screens.Screen;

/**
 * Compile-only stub matching TerraformersMC Mod Menu's {@code ConfigScreenFactory}.
 * Never packaged into any Hydrogen jar.
 */
@FunctionalInterface
public interface ConfigScreenFactory<T extends Screen> {
	T create(Screen parent);
}
