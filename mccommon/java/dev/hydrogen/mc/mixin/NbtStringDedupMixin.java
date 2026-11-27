package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.hw.Tuning;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Canonicalizes short, high-churn NBT compound tag keys ("id", "Pos", "Motion",
 * "Palette", "Name", "Properties", "Sections", etc.) via Hydrogen's bounded
 * lock-free {@link dev.hydrogen.core.mem.StringPool}.
 *
 * Cuts heap duplication and young-generation GC churn during chunk loading and
 * entity synchronization. Automatically stepped aside when FerriteCore or
 * ModernFix is installed.
 */
@Mixin(CompoundTag.class)
public abstract class NbtStringDedupMixin {
	@ModifyVariable(method = "put(Ljava/lang/String;Lnet/minecraft/nbt/Tag;)Lnet/minecraft/nbt/Tag;",
			at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private String hydrogen$canonicalizeKey(String key) {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return key;
		}

		Tuning t = h.tuning();

		if (!t.enabled() || !t.dedupStrings() || !h.compat().allowed(Feature.STRING_DEDUP)) {
			return key;
		}

		return h.stringPool().canonicalize(key);
	}
}
