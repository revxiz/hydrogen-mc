package dev.hydrogen.mc.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.hydrogen.core.HLog;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.mc.mixin.MainTargetAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.OptionalInt;

/** Render-target bridge for 1.21.11 with native Blaze3D FidelityFX CAS sharpening. */
public final class ModernRenderBridge {
	private static final String CAS_VERT = """
			#version 330
			out vec2 texCoord;
			void main() {
			    vec2 uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
			    gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
			    texCoord = uv;
			}
			""";

	private static final String CAS_FRAG = """
			#version 330
			uniform sampler2D InSampler;
			layout(std140) uniform Globals {
			    ivec3 CameraBlockPos;
			    vec3 CameraOffset;
			    vec2 ScreenSize;
			    float GlintAlpha;
			    float GameTime;
			    int MenuBlurRadius;
			    int UseRgss;
			};
			in vec2 texCoord;
			out vec4 fragColor;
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

	private static RenderPipeline casPipeline;
	private static boolean casFailed;

	private ModernRenderBridge() {
	}

	public static RenderTarget mainTarget(Minecraft mc) {
		return ((MainTargetAccessor) mc).hydrogen$mainTarget();
	}

	public static void setMainTarget(Minecraft mc, RenderTarget target) {
		((MainTargetAccessor) mc).hydrogen$setMainTarget(target);
	}

	public static boolean canScaleWorld(Minecraft mc) {
		return mc != null && mc.gameRenderer != null && mc.gameRenderer.currentPostEffect() == null;
	}

	/** Clears color and standard depth (1.0 in 1.21.11) before world rendering starts. */
	public static void clearTarget(RenderTarget target) {
		if (target == null || target.getColorTexture() == null || target.getDepthTexture() == null) {
			return;
		}

		RenderSystem.getDevice().createCommandEncoder()
				.clearColorAndDepthTextures(target.getColorTexture(), 0xFF000000, target.getDepthTexture(), 1.0D);
	}

	public static RenderTarget createTarget(String label, int width, int height) {
		return new TextureTarget(label, width, height, true);
	}

	private static RenderPipeline resolveCas(Hydrogen h) {
		if (casFailed) {
			return null;
		}

		if (casPipeline != null) {
			return casPipeline;
		}

		try {
			RenderPipeline p = RenderPipeline.builder()
					.withLocation(Identifier.fromNamespaceAndPath("hydrogen", "pipeline/cas_upscale"))
					.withVertexShader(Identifier.fromNamespaceAndPath("hydrogen", "core/cas_upscale"))
					.withFragmentShader(Identifier.fromNamespaceAndPath("hydrogen", "core/cas_upscale"))
					.withUniform("Globals", UniformType.UNIFORM_BUFFER)
					.withSampler("InSampler")
					.withCull(false)
					.withDepthWrite(false)
					.withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
					.withVertexFormat(DefaultVertexFormat.EMPTY, VertexFormat.Mode.TRIANGLES)
					.build();
			RenderSystem.getDevice().precompilePipeline(p, (id, type) ->
					type == ShaderType.VERTEX ? CAS_VERT : CAS_FRAG);
			casPipeline = p;
			HLog.once("cas-ready", "Hydrogen: FidelityFX CAS sharpening pass ready (Blaze3D)");
			return p;
		} catch (Throwable t) {
			casFailed = true;
			h.compat().tripBreaker(Feature.CAS_SHARPENING, "ModernRenderBridge.1.21.11", t);
			return null;
		}
	}

	/** Draws {@code src} over {@code dst} with CAS sharpening or plain blit (with same-frame fallback). */
	public static boolean upscale(RenderTarget src, RenderTarget dst, boolean linear, boolean wantCas, Hydrogen h) {
		RenderPipeline cas = wantCas ? resolveCas(h) : null;

		if (cas != null) {
			try {
				drawBlit(src, dst, linear, cas, "Hydrogen CAS upscale");
				return true;
			} catch (Throwable t) {
				casFailed = true;
				casPipeline = null;
				h.compat().tripBreaker(Feature.CAS_SHARPENING, "ModernRenderBridge.1.21.11.draw", t);
			}
		}

		drawBlit(src, dst, linear, RenderPipelines.TRACY_BLIT, "Hydrogen upscale");
		return false;
	}

	private static void drawBlit(RenderTarget src, RenderTarget dst, boolean linear,
			RenderPipeline pipeline, String label) {
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> label, dst.getColorTextureView(), OptionalInt.empty())) {
			pass.setPipeline(pipeline);
			RenderSystem.bindDefaultUniforms(pass);
			pass.bindTexture("InSampler", src.getColorTextureView(),
					RenderSystem.getSamplerCache().getClampToEdge(linear ? FilterMode.LINEAR : FilterMode.NEAREST));
			pass.draw(0, 3);
		}
	}
}
