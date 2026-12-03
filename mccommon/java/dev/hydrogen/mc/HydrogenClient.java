package dev.hydrogen.mc;

import dev.hydrogen.core.HLog;
import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.cpu.ThreadRole;
import dev.hydrogen.core.diag.BugReportBuilder;
import dev.hydrogen.core.gpu.EvictionController;
import dev.hydrogen.core.gpu.VramSnapshot;
import dev.hydrogen.core.hw.DisplayInfo;
import dev.hydrogen.core.hw.GpuInfo;
import dev.hydrogen.mc.gl.DisplayProbe;
import dev.hydrogen.mc.gl.VramProbe;
import dev.hydrogen.mc.loader.LoaderBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Per-tick client driver, called from the end of {@code Minecraft.tick()} by a
 * mixin, so it needs no loader event API. Everything here uses Minecraft APIs
 * that are identical on every supported version; the pieces that are not live
 * behind {@link ClientBridge}.
 */
public final class HydrogenClient {
	private static final HydrogenClient INSTANCE = new HydrogenClient();

	/** Coarse clock for texture use stamps, written once per frame. */
	public static volatile long frameClockMs;
	/** Nanosecond timestamp when GameRenderer.render finished (before swap/present wait). */
	public static volatile long renderDoneNanos;
	/** Latest non-blocking OpenGL timer query duration in nanos (-1 when unavailable). */
	public static volatile long lastGpuWorkNanos = -1L;

	private final VramProbe vramProbe = new VramProbe();
	private final double[] camera = new double[5];

	private boolean graphicsReady;
	private boolean failed;
	private long lastDisplayCheckMs;
	private DisplayInfo lastDisplay = DisplayInfo.UNKNOWN;
	private boolean wasInWorld;
	private Object lastLevel;
	private int ticks;
	private volatile boolean pendingConfigScreen;

	private HydrogenClient() {
	}

	public static void requestConfigScreen() {
		INSTANCE.pendingConfigScreen = true;
	}

	public static void onEndTick(Minecraft mc) {
		INSTANCE.tick(mc);
	}

	public static boolean inWorld(Minecraft mc) {
		return mc.level != null && mc.player != null;
	}

	private void tick(Minecraft mc) {
		if (pendingConfigScreen) {
			pendingConfigScreen = false;
			ClientBridge.openConfigScreen(mc, null);
		}

		Hydrogen h = Hydrogen.get();

		if (h == null || failed || !h.enabled()) {
			return;
		}

		try {
			h.bindCurrentThread(ThreadRole.RENDER);
			ticks++;

			if (!graphicsReady) {
				initGraphics(mc, h);
			}

			trackDisplay(mc, h);
			boolean inWorld = trackWorld(mc, h);
			updateIdle(mc, h, inWorld);

			if (inWorld) {
				feedCamera(mc, h);
				feedActivity(mc, h);

				if (!h.idle().shouldPauseBackgroundWork()) {
					runGc(mc, h);
					runVram(mc, h);
				}

				DeferredSections.replay(mc, h.lastFrameMs(), h.budget().targetFrameMs(),
						h.cpuThrottle().chunkBudgetScale());
			} else if (!h.idle().shouldPauseBackgroundWork()) {
				runGc(mc, h);
			}
		} catch (Throwable t) {
			// Stop for the session rather than throwing every tick.
			failed = true;
			HLog.warnOnce("client-tick", "Hydrogen: client tick hook failed, disabling it", t);
		}
	}

	private void updateIdle(Minecraft mc, Hydrogen h, boolean inWorld) {
		boolean focused = ClientBridge.isWindowFocused(mc);
		boolean minimized = ClientBridge.isWindowMinimized(mc);
		boolean paused = mc.isPaused();
		long now = System.currentTimeMillis();
		boolean onBattery = h.onBattery(now);
		boolean guardAllowed = h.compat().allowed(Feature.IDLE_THROTTLE);

		boolean meshResumed = h.idle().update(focused, minimized, paused, inWorld, onBattery, guardAllowed, now);

		if (meshResumed && h.compat().allowed(Feature.IDLE_MESH_PAUSE)) {
			ClientBridge.resumeChunkMeshing(mc);
		}
	}

	private void feedActivity(Minecraft mc, Hydrogen h) {
		if (mc.player == null || mc.level == null) {
			return;
		}

		Vec3 motion = mc.player.getDeltaMovement();
		double speed = Math.sqrt(motion.x * motion.x + motion.z * motion.z);
		boolean gliding = mc.player.isFallFlying();
		boolean inVehicle = mc.player.isPassenger();
		boolean combat = mc.player.hurtTime > 0 || mc.options.keyAttack.isDown();
		int nearbyEntities = mc.level.getEntityCount();
		h.activity().update(speed, gliding, inVehicle, combat, nearbyEntities, System.currentTimeMillis());
	}

	/** Toggles the live Mini-HUD overlay (shared by /hydrogen hud and optional keybind). */
	public static void toggleMiniHud(Minecraft mc, boolean persist) {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return;
		}

		boolean next = !h.config().bool("hud.overlay.enabled");

		if (persist) {
			h.config().set("hud.overlay.enabled", String.valueOf(next));
			h.config().save();
		} else {
			h.config().override("hud.overlay.enabled", String.valueOf(next));
		}

		h.budget().refresh();
		ClientBridge.sendChat(mc, "[Hydrogen] Mini-HUD " + (next ? "ON (" + h.tuning().miniHudPosition().configValue() + ")" : "OFF") + ".");
	}

	/**
	 * Builds an anonymized Markdown bug report, copies it to the system clipboard,
	 * and writes a local fallback copy to {@code config/hydrogen-report.md}.
	 */
	public static String exportBugReport(Minecraft mc) {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return "Hydrogen core is inactive.";
		}

		BugReportBuilder.Context ctx = BugReportBuilder.Context.live(
				LoaderBridge.modVersion(),
				ClientBridge.minecraftVersion(),
				LoaderBridge.name(),
				LoaderBridge.loaderVersion(),
				ClientBridge.sessionUsername(mc),
				ClientBridge.sessionUuid(mc));
		String markdown = h.buildBugReport(ctx);

		boolean copied = ClientBridge.setClipboard(mc, markdown);
		boolean written = false;

		try {
			Path out = LoaderBridge.configDir().resolve("hydrogen-report.md");

			if (out.getParent() != null) {
				Files.createDirectories(out.getParent());
			}

			Files.writeString(out, markdown, StandardCharsets.UTF_8);
			written = true;
		} catch (Throwable t) {
			HLog.warnOnce("report-write", "Hydrogen: could not write fallback bug report file", t);
		}

		if (copied && written) {
			return "Anonymized bug report copied to clipboard and saved to config/hydrogen-report.md.";
		}

		if (copied) {
			return "Anonymized bug report copied to clipboard.";
		}

		if (written) {
			return "Clipboard unavailable; anonymized bug report saved to config/hydrogen-report.md.";
		}

		return "Failed to copy or write bug report.";
	}

	private void initGraphics(Minecraft mc, Hydrogen h) {
		GpuInfo gpu = ClientBridge.probeGpu(vramProbe, h.compat().vulkanMod());
		DisplayInfo display = probeDisplay(mc, h);

		h.hardware().setRenderDistanceChunks(mc.options.renderDistance().get());
		h.hardware().setFovDegrees(mc.options.fov().get());
		h.onGraphicsReady(display, gpu);

		lastDisplay = display;
		graphicsReady = true;
	}

	private DisplayInfo probeDisplay(Minecraft mc, Hydrogen h) {
		double guiScale = mc.getWindow().getGuiScale();
		int limit = mc.options.framerateLimit().get();
		boolean vsync = mc.options.enableVsync().get();

		// When Ixeris moves GLFW polling off the render thread, avoid calling GLFW
		// window queries from the render thread after the initial probe.
		if (h.compat().ixeris() && graphicsReady) {
			int w = Math.max(1, mc.getWindow().getWidth());
			int hgt = Math.max(1, mc.getWindow().getHeight());
			return new DisplayInfo(w, hgt, lastDisplay.monitorWidth(), lastDisplay.monitorHeight(),
					lastDisplay.refreshHz(), lastDisplay.contentScale(),
					guiScale > 0.0D ? guiScale : 1.0D, Math.max(0, limit), vsync);
		}

		return DisplayProbe.probe(ClientBridge.windowHandle(mc), guiScale, limit, vsync);
	}

	/**
	 * Re-probes once a second. A new size, refresh rate or DPI re-runs calibration;
	 * a changed frame limiter or vsync only moves the target, which used to wait
	 * for the next window resize.
	 */
	private void trackDisplay(Minecraft mc, Hydrogen h) {
		long now = System.currentTimeMillis();

		if (now - lastDisplayCheckMs < 1000L) {
			return;
		}

		lastDisplayCheckMs = now;
		h.hardware().setRenderDistanceChunks(mc.options.renderDistance().get());
		h.hardware().setFovDegrees(mc.options.fov().get());

		DisplayInfo d = probeDisplay(mc, h);

		if (d.equals(lastDisplay)) {
			return;
		}

		boolean geometry = d.framebufferWidth() != lastDisplay.framebufferWidth()
				|| d.framebufferHeight() != lastDisplay.framebufferHeight()
				|| d.refreshHz() != lastDisplay.refreshHz()
				|| d.contentScale() != lastDisplay.contentScale();

		lastDisplay = d;
		h.onDisplayChanged(d, geometry);
	}

	private boolean trackWorld(Minecraft mc, Hydrogen h) {
		boolean inWorld = mc.level != null && mc.player != null;

		if (mc.level != lastLevel) {
			// Deferred coordinates belong to the level they came from.
			DeferredSections.clear();

			if (lastLevel != null && mc.level != null) {
				h.onDimensionChange();
			}

			lastLevel = mc.level;
		}

		if (inWorld && !wasInWorld) {
			h.onWorldJoin();
		} else if (!inWorld && wasInWorld) {
			h.onWorldLeave();
		}

		wasInWorld = inWorld;
		return inWorld;
	}

	/** The live camera: in third person it is not at the player's eyes. */
	private void feedCamera(Minecraft mc, Hydrogen h) {
		Vec3 motion = mc.player.getDeltaMovement();

		if (!ClientBridge.camera(mc, camera)) {
			camera[0] = mc.player.getX();
			camera[1] = mc.player.getEyeY();
			camera[2] = mc.player.getZ();
			camera[3] = mc.player.getYRot();
			camera[4] = mc.player.getXRot();
		}

		h.cone().updateCamera(camera[0], camera[1], camera[2], camera[3], camera[4], motion.x, motion.z);
		boolean camInSolid = WorldOcclusion.isCameraInSolid(mc.level, camera[0], camera[1], camera[2]);
		h.occlusion().updateCamera(camera[0], camera[1], camera[2], ticks, camInSolid);
	}

	private void runGc(Minecraft mc, Hydrogen h) {
		double speed = 0.0D;

		if (mc.player != null) {
			Vec3 m = mc.player.getDeltaMovement();
			speed = Math.sqrt(m.x * m.x + m.z * m.z);

			if (mc.player.hurtTime > 0 || mc.options.keyAttack.isDown() || mc.options.keyUse.isDown()) {
				h.gc().markAction();
			}
		}

		h.gc().tick(speed, ClientBridge.screenOpen(mc), mc.isPaused());
	}

	/** VRAM moves slowly; four reads a second are plenty and keep driver queries off most frames. */
	private void runVram(Minecraft mc, Hydrogen h) {
		if (!vramProbe.usable() || ticks % 5 != 0) {
			return;
		}

		VramSnapshot snapshot = vramProbe.read();
		h.setVram(snapshot);

		EvictionController.Action action = h.takeEvictionAction();

		if (action != EvictionController.Action.NONE && h.compat().allowed(Feature.VRAM_EVICTION)) {
			TextureEvictor.run(mc, h, action, snapshot);
		}

		h.eviction().relaxCap(snapshot, mc.options.renderDistance().get(), System.currentTimeMillis());
	}
}
