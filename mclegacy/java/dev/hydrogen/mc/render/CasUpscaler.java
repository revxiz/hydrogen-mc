package dev.hydrogen.mc.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.hydrogen.core.HLog;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.gpu.CasPolicy;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * Single-pass AMD FidelityFX Contrast-Adaptive Sharpening (CAS) upscaler for
 * OpenGL 3.2+ (Minecraft 1.20.x and 1.21.1).
 *
 * Uses a zero-VBO fullscreen triangle generated from {@code gl_VertexID} and
 * restores every OpenGL state slot it touches so vanilla HUD, text and modded
 * overlays never see stale bindings. Any driver failure trips the CAS safety
 * breaker and falls back seamlessly to plain {@code glBlitFrameBuffer}.
 */
public final class CasUpscaler {
	private static final String VERT_SRC = """
			#version 150 core
			out vec2 vUv;
			void main() {
			    vec2 uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
			    gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
			    vUv = uv;
			}
			""";

	private static final String FRAG_SRC = """
			#version 150 core
			uniform sampler2D uTex;
			uniform vec2 uInvSrcSize;
			uniform float uPeak;
			in vec2 vUv;
			out vec4 fragColor;
			void main() {
			    vec3 b = texture(uTex, vUv + vec2(0.0, -uInvSrcSize.y)).rgb;
			    vec3 d = texture(uTex, vUv + vec2(-uInvSrcSize.x, 0.0)).rgb;
			    vec3 e = texture(uTex, vUv).rgb;
			    vec3 f = texture(uTex, vUv + vec2(uInvSrcSize.x, 0.0)).rgb;
			    vec3 h = texture(uTex, vUv + vec2(0.0, uInvSrcSize.y)).rgb;
			    vec3 mn = min(min(min(d, e), min(f, b)), h);
			    vec3 mx = max(max(max(d, e), max(f, b)), h);
			    vec3 rcpMx = 1.0 / max(mx, vec3(1e-5));
			    vec3 amp = clamp(min(mn, 1.0 - mx) * rcpMx, 0.0, 1.0);
			    vec3 w = sqrt(amp) * uPeak;
			    vec3 outColor = clamp((e + (b + d + f + h) * w) / (1.0 + 4.0 * w), 0.0, 1.0);
			    fragColor = vec4(outColor, 1.0);
			}
			""";

	private static int program;
	private static int vao;
	private static int uTexLoc = -1;
	private static int uInvSrcSizeLoc = -1;
	private static int uPeakLoc = -1;
	private static boolean failed;

	private CasUpscaler() {
	}

	/**
	 * Draws {@code src} into {@code dst} with FidelityFX CAS sharpening.
	 *
	 * @return true when CAS succeeded; false if the caller should fall back to plain blit
	 */
	public static boolean upscale(RenderTarget src, RenderTarget dst, float sharpness, Hydrogen h) {
		if (failed || sharpness <= 0.01F || !h.compat().allowed(Feature.CAS_SHARPENING)) {
			return false;
		}

		try {
			if (!ensureReady(h)) {
				return false;
			}

			int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
			int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
			int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
			boolean prevDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
			boolean prevBlend = GL11.glIsEnabled(GL11.GL_BLEND);
			boolean prevCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
			boolean prevScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
			boolean prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);

			GL13.glActiveTexture(GL13.GL_TEXTURE0);
			int prevTex2D = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);

			try {
				dst.bindWrite(true);
				GL11.glDisable(GL11.GL_DEPTH_TEST);
				GL11.glDisable(GL11.GL_BLEND);
				GL11.glDisable(GL11.GL_CULL_FACE);
				GL11.glDisable(GL11.GL_SCISSOR_TEST);
				GL11.glDepthMask(false);
				GL11.glColorMask(true, true, true, true);

				GL11.glBindTexture(GL11.GL_TEXTURE_2D, src.getColorTextureId());
				GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
				GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);

				GL20.glUseProgram(program);
				GL20.glUniform1i(uTexLoc, 0);
				GL20.glUniform2f(uInvSrcSizeLoc, 1.0F / Math.max(1, src.width), 1.0F / Math.max(1, src.height));
				GL20.glUniform1f(uPeakLoc, CasPolicy.peakWeight(sharpness));

				GL30.glBindVertexArray(vao);
				GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
				return true;
			} finally {
				GL30.glBindVertexArray(prevVao);
				GL20.glUseProgram(prevProgram);
				GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex2D);
				GL13.glActiveTexture(prevActiveTex);
				GL11.glDepthMask(prevDepthMask);

				if (prevDepth) {
					GL11.glEnable(GL11.GL_DEPTH_TEST);
				}

				if (prevBlend) {
					GL11.glEnable(GL11.GL_BLEND);
				}

				if (prevCull) {
					GL11.glEnable(GL11.GL_CULL_FACE);
				}

				if (prevScissor) {
					GL11.glEnable(GL11.GL_SCISSOR_TEST);
				}
			}
		} catch (Throwable t) {
			failed = true;
			h.compat().tripBreaker(Feature.CAS_SHARPENING, "CasUpscaler.upscale", t);
			return false;
		}
	}

	private static boolean ensureReady(Hydrogen h) {
		if (program != 0) {
			return true;
		}

		int vs = compile(GL20.GL_VERTEX_SHADER, VERT_SRC);
		int fs = compile(GL20.GL_FRAGMENT_SHADER, FRAG_SRC);

		if (vs == 0 || fs == 0) {
			if (vs != 0) {
				GL20.glDeleteShader(vs);
			}

			if (fs != 0) {
				GL20.glDeleteShader(fs);
			}

			failed = true;
			h.compat().tripBreaker(Feature.CAS_SHARPENING, "CasUpscaler.compile",
					new IllegalStateException("CAS GLSL shader compilation failed"));
			return false;
		}

		int p = GL20.glCreateProgram();
		GL20.glAttachShader(p, vs);
		GL20.glAttachShader(p, fs);
		GL20.glLinkProgram(p);
		GL20.glDeleteShader(vs);
		GL20.glDeleteShader(fs);

		if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
			String log = GL20.glGetProgramInfoLog(p);
			GL20.glDeleteProgram(p);
			failed = true;
			h.compat().tripBreaker(Feature.CAS_SHARPENING, "CasUpscaler.link",
					new IllegalStateException("CAS program link failed: " + log));
			return false;
		}

		program = p;
		uTexLoc = GL20.glGetUniformLocation(p, "uTex");
		uInvSrcSizeLoc = GL20.glGetUniformLocation(p, "uInvSrcSize");
		uPeakLoc = GL20.glGetUniformLocation(p, "uPeak");
		vao = GL30.glGenVertexArrays();
		HLog.once("cas-ready", "Hydrogen: FidelityFX CAS sharpening pass ready (OpenGL)");
		return true;
	}

	private static int compile(int type, String src) {
		int s = GL20.glCreateShader(type);
		GL20.glShaderSource(s, src);
		GL20.glCompileShader(s);

		if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
			GL20.glDeleteShader(s);
			return 0;
		}

		return s;
	}

	public static void dispose() {
		if (program != 0) {
			try {
				GL20.glDeleteProgram(program);
			} catch (Throwable ignored) {
			}

			program = 0;
		}

		if (vao != 0) {
			try {
				GL30.glDeleteVertexArrays(vao);
			} catch (Throwable ignored) {
			}

			vao = 0;
		}
	}
}
