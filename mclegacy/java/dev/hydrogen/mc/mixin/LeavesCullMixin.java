package dev.hydrogen.mc.mixin;

import dev.hydrogen.mc.LeafCullHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Visual-preserving depth-2 interior leaf culling on 1.20.1 and 1.21.1.
 * Keeps two full leaf layers on every exterior canopy surface so trees remain
 * lush and opaque while culling deep interior leaf faces. Stepped aside when
 * Sodium, MoreCulling or CullLeaves is installed.
 */
@Mixin(Block.class)
public abstract class LeavesCullMixin {
	@Inject(method = "shouldRenderFace(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Lnet/minecraft/core/BlockPos;)Z",
			at = @At("HEAD"), cancellable = true)
	private static void hydrogen$cullDeepInnerLeafFaces(BlockState state, BlockGetter level, BlockPos pos,
			Direction face, BlockPos neighborPos, CallbackInfoReturnable<Boolean> cir) {
		if (LeafCullHelper.shouldCullLeafFace(level, state, face, neighborPos)) {
			cir.setReturnValue(false);
		}
	}
}
