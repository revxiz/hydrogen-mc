package dev.hydrogen.mc.mixin;

import dev.hydrogen.mc.LeafCullHelper;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Visual-preserving depth-2 interior leaf culling on 1.21.11.
 * Keeps two full leaf layers on every exterior canopy surface so trees stay
 * dense and dark while culling deep interior faces. Stepped aside when Sodium,
 * MoreCulling or CullLeaves is installed.
 */
@Mixin(ModelBlockRenderer.class)
public abstract class LeavesCullMixin {
	@Inject(method = "shouldRenderFace(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/world/level/block/state/BlockState;ZLnet/minecraft/core/Direction;Lnet/minecraft/core/BlockPos;)Z",
			at = @At("HEAD"), cancellable = true)
	private static void hydrogen$cullDeepInnerLeafFaces(BlockAndTintGetter level, BlockState state, boolean checkSides,
			Direction face, BlockPos neighborPos, CallbackInfoReturnable<Boolean> cir) {
		if (checkSides && LeafCullHelper.shouldCullLeafFace(level, state, face, neighborPos)) {
			cir.setReturnValue(false);
		}
	}
}
