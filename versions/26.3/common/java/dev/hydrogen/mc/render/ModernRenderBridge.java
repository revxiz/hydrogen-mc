package dev.hydrogen.mc.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.hydrogen.core.HLog;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.mc.mixin.MainTargetAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.joml.Vector4f;

import java.util.Optional;

/**
 * Render-target bridge for 26.3's RenderPearl layer (OpenGL and Vulkan),
 * featuring native single-pass AMD FidelityFX CAS sharpening that compiles
 * cleanly through RenderPearl's shader pipeline on either backend.
 */
public final class ModernRenderBridge {
	private static final Vector4f CLEAR_COLOR = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F);

	private static final String CAS_VERT = """
			#version 330
			#extension GL_ARB_separate_shader_objects : require
			layout(location = 0) out vec2 texCoord;
			void main() {
			    vec2 uv = vec2((gl_VertexIndex << 1) & 2, gl_VertexIndex & 2);
			    gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
			    texCoord = uv;
			}
			""";

	// Matches 26.3's Globals std140 layout verbatim (CameraBlockPos, GlintAlpha, CameraOffset, GameTime, ScreenSize).
	private static final String CAS_FRAG = """
			#version 330
			#extension GL_ARB_separate_shader_objects : require
			uniform sampler2D InSampler;
			layout(std140) uniform Globals {
			    ivec3 CameraBlockPos;
			    float GlintAlpha;
			    vec3 CameraOffset;
			    float GameTime;
			    vec2 ScreenSize;
			    int MenuBlurRadius;
			    int UseRgss;
			};
			layout(location = 0) in vec2 texCoord;
			layout(location = 0) out vec4 fragColor;
			void main() {
			    vec2 srcSize = vec2(textureSize(InSampler, 0));
			    vec2 px = 1.0 / max(srcSize, vec2(1.0));
			    float scale = clamp(srcSize.y / max(ScreenSize.y, 1.0), 0.4, 1.0);
			    float sharp = clamp(0.15 + (1.0 - scale) * 2.25, 0.20, 0.85);
			    float peak = -1.0 / mix(8.0, 5.0, sharp);
			    vec3 b = max(texture(InSampler, texCoord + vec2(0.0, -px.y)).rgb, vec3(0.0));
			    vec3 d = max(texture(InSampler, texCoord + vec2(-px.x, 0.0)).rgb, vec3(0.0));
			    vec3 e = max(texture(InSampler, texCoord).rgb, vec3(0.0));
			    vec3 f = max(texture(InSampler, texCoord + vec2(px.x, 0.0)).rgb, vec3(0.0));
			    vec3 h = max(texture(InSampler, texCoord + vec2(0.0, px.y)).rgb, vec3(0.0));
			    vec3 mn = min(min(min(d, e), min(f, b)), h);
			    vec3 mx = max(max(max(d, e), max(f, b)), h);
			    vec3 amp = clamp(min(mn, 1.0 - mx) / max(mx, vec3(1e-5)), 0.0, 1.0);
			    vec3 w = sqrt(max(amp, vec3(0.0))) * peak;
			    vec3 denom = max(vec3(1.0) + 4.0 * w, vec3(1e-4));
			    fragColor = vec4(clamp((e + (b + d + f + h) * w) / denom, 0.0, 1.0), 1.0);
			}
			""";

	private static CompiledRenderPipeline compiledCas;
	private static boolean casFailed;

	private ModernRenderBridge() {
	}

	public static RenderTarget mainTarget(Minecraft mc) {
		return ((MainTargetAccessor) mc.gameRenderer).hydrogen$mainTarget();
	}

	public static void setMainTarget(Minecraft mc, RenderTarget target) {
		((MainTargetAccessor) mc.gameRenderer).hydrogen$setMainTarget(target);
	}

	/**
	 * Pauses DRS while post-effects are active so full-resolution {@code hud3DTarget}
	 * depth never pairs with a scaled color attachment in {@code render3dHud}.
	 */
	public static boolean canScaleWorld(Minecraft mc) {
		return mc != null && mc.gameRenderer != null
				&& mc.gameRenderer.getAppliedPostEffects().isEmpty()
				&& mc.gameRenderer.getRequestedPostEffects().isEmpty();
	}

	/** Clears color and Reverse-Z depth (0.0 in 26.3) before world rendering starts. */
	public static void clearTarget(RenderTarget target) {
		if (target == null || target.getColorTexture() == null || target.getDepthTexture() == null) {
			return;
		}

		RenderSystem.getDevice().createCommandEncoder()
				.clearColorAndDepthTextures(target.getColorTexture(), CLEAR_COLOR, target.getDepthTexture(), 0.0D);
	}

	/** Same formats as vanilla's main target, so every world pipeline accepts it. */
	public static RenderTarget createTarget(String label, int width, int height) {
		return new TextureTarget(label, width, height, GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
	}

	private static CompiledRenderPipeline resolveCas(Hydrogen h) {
		if (casFailed) {
			return null;
		}

		if (compiledCas != null) {
			return compiledCas;
		}

		try {
			RenderPipeline p = RenderPipeline.builder()
					.withLocation(Identifier.fromNamespaceAndPath("hydrogen", "pipeline/cas_upscale"))
					.withVertexShader(Identifier.fromNamespaceAndPath("hydrogen", "core/cas_upscale"))
					.withFragmentShader(Identifier.fromNamespaceAndPath("hydrogen", "core/cas_upscale"))
					.withBindGroupLayout(BindGroupLayouts.GLOBALS)
					.withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
					.withCull(false)
					.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
					.withColorTargetState(ColorTargetState.DEFAULT)
					.build();

			try (ShaderSource source = new ShaderSource() {
				@Override
				public String getShader(Identifier id, ShaderType type) {
					return type == ShaderType.VERTEX ? CAS_VERT : CAS_FRAG;
				}

				@Override
				public CachedIncludeSource getInclude(Identifier id) {
					return CachedIncludeSource.createError("unexpected include: " + id);
				}

				@Override
				public void close() {
				}
			}) {
				CompiledRenderPipeline.Pending pending = RenderSystem.getDevice()
						.compilePipeline(p, source, Runnable::run)
						.join();
				compiledCas = pending.finishCompile();
			}

			if (compiledCas == null) {
				throw new IllegalStateException("RenderPearl returned null compiled CAS pipeline");
			}

			HLog.once("cas-ready", "Hydrogen: FidelityFX CAS sharpening pass ready (RenderPearl)");
			return compiledCas;
		} catch (Throwable t) {
			casFailed = true;
			h.compat().tripBreaker(Feature.CAS_SHARPENING, "ModernRenderBridge.26.3", t);
			return null;
		}
	}

	/** Draws {@code src} over {@code dst} with CAS sharpening or plain blit (with same-frame fallback). */
	public static boolean upscale(RenderTarget src, RenderTarget dst, boolean linear, boolean wantCas, Hydrogen h) {
		CompiledRenderPipeline cas = wantCas ? resolveCas(h) : null;

		if (cas != null) {
			try {
				drawBlit(src, dst, linear, cas, "Hydrogen CAS upscale");
				return true;
			} catch (Throwable t) {
				casFailed = true;
				compiledCas = null;
				h.compat().tripBreaker(Feature.CAS_SHARPENING, "ModernRenderBridge.26.3.draw", t);
			}
		}

		drawBlit(src, dst, linear, RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT), "Hydrogen upscale");
		return false;
	}

	private static void drawBlit(RenderTarget src, RenderTarget dst, boolean linear,
			CompiledRenderPipeline pipeline, String label) {
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> label, dst.getColorTextureView(), Optional.empty())) {
			pass.setPipeline(pipeline);
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("InSampler", src.getColorTextureView(),
					RenderSystem.getSamplerCache().getClampToEdge(linear ? FilterMode.LINEAR : FilterMode.NEAREST));
			pass.draw(3, 1, 0, 0);
		}
	}
}
