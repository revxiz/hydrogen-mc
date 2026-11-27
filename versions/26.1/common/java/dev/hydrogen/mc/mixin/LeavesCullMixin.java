package dev.hydrogen.mc.mixin;

import dev.hydrogen.mc.LeafCullHelper;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Visual-preserving depth-2 interior leaf culling on 26.1.x. */
@Mixin(ModelBlockRenderer.class)
public abstract class LeavesCullMixin {
	@Inject(method = "shouldRenderFace(Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;Lnet/minecraft/core/BlockPos;)Z",
			at = @At("HEAD"), cancellable = true)
	private void hydrogen$cullDeepInnerLeafFaces(BlockAndTintGetter level, BlockState state, Direction face,
			BlockPos neighborPos, CallbackInfoReturnable<Boolean> cir) {
		if (LeafCullHelper.shouldCullLeafFace(level, state, face, neighborPos)) {
			cir.setReturnValue(false);
		}
	}
}
