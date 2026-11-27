package dev.hydrogen.mc.mixin;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.mc.ChunkMeshingControl;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Pauses background chunk meshing while the window is minimized or long-unfocused on 1.20.1. */
@Mixin(ChunkRenderDispatcher.class)
public abstract class ChunkMeshingPauseMixin implements ChunkMeshingControl {
	@Invoker("runTask")
	protected abstract void hydrogen$invokeRunTask();

	@Inject(method = "runTask()V", at = @At("HEAD"), cancellable = true)
	private void hydrogen$pauseWhenIdle(CallbackInfo ci) {
		Hydrogen h = Hydrogen.get();

		if (h != null && h.enabled() && h.compat().allowed(Feature.IDLE_MESH_PAUSE) && h.idle().pauseMeshing()) {
			ci.cancel();
		}
	}

	@Override
	public void hydrogen$resumeMeshing() {
		hydrogen$invokeRunTask();
	}
}
