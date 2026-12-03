package dev.hydrogen.mc.gl;

import dev.hydrogen.core.HLog;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GLCapabilities;

/**
 * Non-blocking 4-slot OpenGL {@code GL_TIME_ELAPSED} timer query ring.
 *
 * Strictly checks {@code GL_QUERY_RESULT_AVAILABLE} on queries submitted
 * several frames ago before reading {@code GL_QUERY_RESULT}, and NEVER calls
 * {@code glFinish}, {@code glFlush}, or blocking query reads. Automatically
 * no-ops on RenderPearl Vulkan, macOS contexts without timer queries, or any
 * driver where {@code GL33} timer queries are absent or rejected.
 */
public final class GpuTimerQuery {
	private static final int RING_SIZE = 4;

	private static final int[] QUERY_IDS = new int[RING_SIZE];
	private static final boolean[] IN_FLIGHT = new boolean[RING_SIZE];

	private static boolean initialized;
	private static boolean available;
	private static boolean insideQuery;
	private static int writeCursor;
	private static long lastGpuNanos = -1L;

	private GpuTimerQuery() {
	}

	/** Starts a non-blocking GPU timer query around world rendering when OpenGL timer queries are available. */
	public static void begin(boolean glBackend) {
		if (!glBackend) {
			lastGpuNanos = -1L;
			return;
		}

		if (!initialized) {
			init();
		}

		if (!available || insideQuery) {
			return;
		}

		try {
			// Harvest any completed older slot without stalling.
			pollReadySlot();

			if (IN_FLIGHT[writeCursor]) {
				// Pipeline still has all 4 slots pending; skip this frame rather than stalling.
				return;
			}

			GL15.glBeginQuery(GL33.GL_TIME_ELAPSED, QUERY_IDS[writeCursor]);
			insideQuery = true;
		} catch (Throwable t) {
			disable(t);
		}
	}

	/** Ends the active GPU timer query cleanly. */
	public static void end() {
		if (!insideQuery) {
			return;
		}

		insideQuery = false;

		try {
			GL15.glEndQuery(GL33.GL_TIME_ELAPSED);
			IN_FLIGHT[writeCursor] = true;
			writeCursor = (writeCursor + 1) % RING_SIZE;
			pollReadySlot();
		} catch (Throwable t) {
			disable(t);
		}
	}

	/** Returns the latest non-blocking GPU elapsed time in nanoseconds, or -1 if unavailable. */
	public static long lastGpuNanos() {
		return available ? lastGpuNanos : -1L;
	}

	private static void pollReadySlot() {
		for (int i = 0; i < RING_SIZE; i++) {
			int idx = (writeCursor + i) % RING_SIZE;

			if (!IN_FLIGHT[idx]) {
				continue;
			}

			int ready = GL15.glGetQueryObjecti(QUERY_IDS[idx], GL15.GL_QUERY_RESULT_AVAILABLE);

			if (ready != 0) {
				long ns = GL33.glGetQueryObjectui64(QUERY_IDS[idx], GL15.GL_QUERY_RESULT);
				IN_FLIGHT[idx] = false;

				if (ns > 0L && ns < 2_000_000_000L) {
					lastGpuNanos = ns;
				}
			}
		}
	}

	private static void init() {
		initialized = true;

		try {
			GLCapabilities caps = GL.getCapabilities();

			if (caps == null || !caps.OpenGL33) {
				available = false;
				return;
			}

			for (int i = 0; i < RING_SIZE; i++) {
				int id = GL15.glGenQueries();

				if (id == 0) {
					dispose();
					available = false;
					return;
				}

				QUERY_IDS[i] = id;
				IN_FLIGHT[i] = false;
			}

			available = true;
		} catch (Throwable t) {
			available = false;
		}
	}

	private static void disable(Throwable t) {
		available = false;
		insideQuery = false;
		lastGpuNanos = -1L;
		HLog.warnOnce("gpu-timer-off", "Hydrogen: OpenGL timer queries unavailable; falling back to CPU/wait bottleneck detection", t);
	}

	public static void dispose() {
		insideQuery = false;
		available = false;
		lastGpuNanos = -1L;

		for (int i = 0; i < RING_SIZE; i++) {
			if (QUERY_IDS[i] != 0) {
				try {
					GL15.glDeleteQueries(QUERY_IDS[i]);
				} catch (Throwable ignored) {
				}

				QUERY_IDS[i] = 0;
				IN_FLIGHT[i] = false;
			}
		}
	}
}
