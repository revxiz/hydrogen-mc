package dev.hydrogen.mc.ui;

import dev.hydrogen.core.Hydrogen;
import dev.hydrogen.core.compat.Feature;
import dev.hydrogen.core.config.ConfigSchema;
import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.gc.GcStats;
import dev.hydrogen.core.tune.Baseline;
import dev.hydrogen.mc.ClientBridge;
import dev.hydrogen.mc.HydrogenClient;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Zero-dependency native Minecraft configuration screen shared across every
 * supported Minecraft branch (1.20.1 through 26.3) and loader.
 *
 * Version-specific {@link HydrogenConfigScreen} subclasses only supply the
 * thin 2D chrome drawing pass ({@code GuiGraphics} on 1.20.1-1.21.11 vs
 * {@code GuiGraphicsExtractor} on 26.1-26.3).
 */
public abstract class AbstractHydrogenConfigScreen extends Screen {
	protected record RowInfo(ConfigSchema.Option option, int y, int labelX, int labelWidth) {
	}

	protected static final int HEADER_HEIGHT = 54;
	protected static final int FOOTER_HEIGHT = 54;
	protected static final int ROW_HEIGHT = 24;

	protected final Screen parent;
	protected final List<RowInfo> visibleRows = new ArrayList<>();

	protected ConfigSchema.Category activeCategory = ConfigSchema.Category.RENDERING;
	protected int page;
	protected int totalPages = 1;
	protected boolean confirmResetAll;
	protected String statusNotice = "";
	protected long statusNoticeUntilMs;

	protected AbstractHydrogenConfigScreen(Screen parent) {
		super(Component.literal("Hydrogen 1.3 Configuration"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		clearWidgets();
		visibleRows.clear();

		Hydrogen h = Hydrogen.get();

		if (h == null) {
			addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
					.bounds(width / 2 - 60, height / 2, 120, 20)
					.build());
			return;
		}

		HConfig config = h.config();

		// Top category tabs.
		ConfigSchema.Category[] categories = ConfigSchema.Category.values();
		int tabGap = 4;
		int maxRowWidth = Math.min(width - 24, 520);
		int tabWidth = Math.max(64, (maxRowWidth - tabGap * (categories.length - 1)) / categories.length);
		int totalTabsW = tabWidth * categories.length + tabGap * (categories.length - 1);
		int tabX = (width - totalTabsW) / 2;

		for (ConfigSchema.Category cat : categories) {
			boolean selected = cat == activeCategory;
			Component label = selected
					? Component.literal("[" + cat.title() + "]").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
					: Component.literal(cat.title()).withStyle(ChatFormatting.GRAY);
			addRenderableWidget(Button.builder(label, b -> {
				activeCategory = cat;
				page = 0;
				confirmResetAll = false;
				init();
			}).bounds(tabX, 28, tabWidth, 20)
					.tooltip(Tooltip.create(Component.literal(cat.subtitle())))
					.build());
			tabX += tabWidth + tabGap;
		}

		// Calculate rows per page cleanly for any resolution/GUI scale.
		List<ConfigSchema.Option> options = ConfigSchema.forCategory(activeCategory);
		boolean hasActionRow = activeCategory == ConfigSchema.Category.CALIBRATION
				|| activeCategory == ConfigSchema.Category.DIAGNOSTICS;
		int contentTop = HEADER_HEIGHT + 8;
		int contentBottom = height - FOOTER_HEIGHT - (hasActionRow ? 28 : 4);
		int availableHeight = Math.max(ROW_HEIGHT * 2, contentBottom - contentTop);
		int rowsPerPage = Math.max(2, availableHeight / ROW_HEIGHT);

		totalPages = Math.max(1, (options.size() + rowsPerPage - 1) / rowsPerPage);

		if (page >= totalPages) {
			page = totalPages - 1;
		}

		if (page < 0) {
			page = 0;
		}

		int panelWidth = Math.min(width - 28, 480);
		int leftX = (width - panelWidth) / 2;
		int controlWidth = Math.min(170, Math.max(120, panelWidth / 3 + 16));
		int controlX = leftX + panelWidth - controlWidth;
		int labelWidth = Math.max(80, controlX - leftX - 8);

		int start = page * rowsPerPage;
		int end = Math.min(options.size(), start + rowsPerPage);

		for (int i = start; i < end; i++) {
			ConfigSchema.Option opt = options.get(i);
			int rowY = contentTop + (i - start) * ROW_HEIGHT;
			visibleRows.add(new RowInfo(opt, rowY, leftX, labelWidth));
			addOptionControls(h, config, opt, controlX, rowY, controlWidth);
		}

		// Context action buttons for Calibration and Diagnostics tabs.
		if (hasActionRow) {
			int actionY = height - FOOTER_HEIGHT - 24;

			if (activeCategory == ConfigSchema.Category.CALIBRATION) {
				addRenderableWidget(Button.builder(
						Component.literal("Run Calibration Now").withStyle(ChatFormatting.YELLOW),
						b -> {
							h.calibrator().request(System.currentTimeMillis());
							flashNotice("Calibration started (waits for settled frametimes).");
						}).bounds(leftX, actionY, panelWidth / 2 - 4, 20)
						.tooltip(Tooltip.create(Component.literal("Run a silent calibration pass immediately in-world.")))
						.build());

				addRenderableWidget(Button.builder(
						Component.literal("Reset Saved Baseline").withStyle(ChatFormatting.RED),
						b -> {
							h.calibrator().resetAndRecalibrate(System.currentTimeMillis());
							flashNotice("Cleared persisted baseline; fresh calibration queued.");
							init();
						}).bounds(leftX + panelWidth / 2 + 4, actionY, panelWidth / 2 - 4, 20)
						.tooltip(Tooltip.create(Component.literal("Delete config/hydrogen-baseline.properties and recalibrate fresh.")))
						.build());
			} else if (activeCategory == ConfigSchema.Category.DIAGNOSTICS) {
				int thirdW = (panelWidth - 8) / 3;
				addRenderableWidget(Button.builder(
						Component.literal("Export Bug Report").withStyle(ChatFormatting.GREEN),
						b -> {
							String msg = HydrogenClient.exportBugReport(minecraft);
							flashNotice(msg);
						}).bounds(leftX, actionY, thirdW, 20)
						.tooltip(Tooltip.create(Component.literal(
								"Copy a compact, anonymized Markdown bug report to clipboard (and save config/hydrogen-report.md).")))
						.build());

				addRenderableWidget(Button.builder(
						Component.literal("Clear Stutters").withStyle(ChatFormatting.YELLOW),
						b -> {
							h.stutters().reset();
							flashNotice("Cleared recorded session stutter history.");
						}).bounds(leftX + thirdW + 4, actionY, thirdW, 20)
						.build());

				addRenderableWidget(Button.builder(
						Component.literal("Reload Disk").withStyle(ChatFormatting.AQUA),
						b -> {
							config.reload();
							h.syncConflictGuardFlag();
							h.budget().refresh();
							flashNotice("Reloaded config/hydrogen.properties from disk.");
							init();
						}).bounds(leftX + (thirdW + 4) * 2, actionY, panelWidth - (thirdW + 4) * 2, 20)
						.build());
			}
		}

		// Footer buttons: Prev / Next, Reset Tab, Reset All, Done.
		int footerBtnY = height - 26;
		int btnW = Math.min(92, Math.max(66, (panelWidth - 20) / 5));

		Button prevBtn = Button.builder(Component.literal("< Prev"), b -> {
			if (page > 0) {
				page--;
				init();
			}
		}).bounds(leftX, footerBtnY, 54, 20).build();
		prevBtn.active = page > 0;
		addRenderableWidget(prevBtn);

		Button nextBtn = Button.builder(Component.literal("Next >"), b -> {
			if (page + 1 < totalPages) {
				page++;
				init();
			}
		}).bounds(leftX + 58, footerBtnY, 54, 20).build();
		nextBtn.active = page + 1 < totalPages;
		addRenderableWidget(nextBtn);

		int rightEnd = leftX + panelWidth;
		int doneW = Math.max(70, btnW);
		int resetAllW = Math.max(80, btnW + 8);
		int resetTabW = Math.max(76, btnW);

		addRenderableWidget(Button.builder(
				Component.literal("Reset Tab"),
				b -> {
					config.resetKeys(ConfigSchema.keysForCategory(activeCategory));
					applyAndSave(h, config, "Reset " + activeCategory.title() + " settings to defaults.");
					confirmResetAll = false;
					init();
				}).bounds(rightEnd - doneW - resetAllW - resetTabW - 12, footerBtnY, resetTabW, 20)
				.tooltip(Tooltip.create(Component.literal("Restore defaults for the current tab and save.")))
				.build());

		Component resetAllText = confirmResetAll
				? Component.literal("Confirm Reset!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
				: Component.literal("Reset All");
		addRenderableWidget(Button.builder(
				resetAllText,
				b -> {
					if (!confirmResetAll) {
						confirmResetAll = true;
						flashNotice("Click 'Confirm Reset!' again to reset every Hydrogen setting.");
						init();
						return;
					}

					confirmResetAll = false;
					config.resetAllToDefaults();
					applyAndSave(h, config, "All Hydrogen settings reset to defaults and saved.");
					init();
				}).bounds(rightEnd - doneW - resetAllW - 6, footerBtnY, resetAllW, 20)
				.tooltip(Tooltip.create(Component.literal("Restore every Hydrogen option to its default value.")))
				.build());

		addRenderableWidget(Button.builder(
				Component.literal("Done").withStyle(ChatFormatting.GREEN),
				b -> onClose()).bounds(rightEnd - doneW, footerBtnY, doneW, 20).build());
	}

	private void addOptionControls(Hydrogen h, HConfig config, ConfigSchema.Option opt, int x, int y, int w) {
		String raw = config.raw(opt.key());
		Tooltip tip = buildOptionTooltip(h, opt, raw);

		Feature feat = ConfigSchema.featureForKey(opt.key());

		if (feat != null && !h.compat().allowed(feat)) {
			String reason = h.compat().disableReason(feat);
			String badge = reason.isEmpty() ? "GUARD: OFF" : "GUARD: " + trimTo(shortModLabel(reason), 14);
			Button locked = Button.builder(Component.literal(badge).withStyle(ChatFormatting.GOLD), b -> {})
					.bounds(x, y, w, 20)
					.tooltip(tip)
					.build();
			locked.active = false;
			addRenderableWidget(locked);
			return;
		}

		if (opt.kind() == ConfigSchema.Kind.BOOL || opt.kind() == ConfigSchema.Kind.TRISTATE
				|| opt.kind() == ConfigSchema.Kind.CHOICE) {
			Component btnLabel = formatToggleLabel(h, opt, raw);
			addRenderableWidget(Button.builder(btnLabel, b -> {
				String next = ConfigSchema.cycle(opt, config.raw(opt.key()));
				config.set(opt.key(), next);
				applyAndSave(h, config, "Saved " + opt.key() + " = " + next);

				if ("compat.ignoreConflictGuard".equals(opt.key()) || "compat.autoResolve".equals(opt.key())) {
					init();
					return;
				}

				b.setMessage(formatToggleLabel(h, opt, next));
				b.setTooltip(buildOptionTooltip(h, opt, next));
			}).bounds(x, y, w, 20).tooltip(tip).build());
			return;
		}

		// Numeric or Numeric-or-Auto: [-] [EditBox] [+] [Auto?]
		boolean hasAuto = opt.allowAuto();
		int stepBtnW = 18;
		int autoBtnW = hasAuto ? 34 : 0;
		int gap = 2;
		int boxW = Math.max(44, w - stepBtnW * 2 - autoBtnW - gap * (hasAuto ? 3 : 2));

		int curX = x;
		EditBox box = new EditBox(font, curX + stepBtnW + gap, y + 1, boxW, 18, Component.literal(opt.label()));
		box.setMaxLength(16);
		box.setValue(raw);
		box.setTooltip(tip);
		box.setResponder(text -> {
			String valid = ConfigSchema.validate(opt, text);

			if (valid != null && !valid.equalsIgnoreCase(config.raw(opt.key()))) {
				config.set(opt.key(), valid);
				applyAndSave(h, config, "Saved " + opt.key() + " = " + valid);
			}
		});

		addRenderableWidget(Button.builder(Component.literal("-"), b -> {
			String next = ConfigSchema.stepNumeric(opt, config.raw(opt.key()), -1,
					ConfigSchema.defaultStepSeed(h, opt));
			config.set(opt.key(), next);
			box.setValue(next);
			applyAndSave(h, config, "Saved " + opt.key() + " = " + next);
		}).bounds(curX, y, stepBtnW, 20).tooltip(tip).build());

		addRenderableWidget(box);
		curX += stepBtnW + gap + boxW + gap;

		addRenderableWidget(Button.builder(Component.literal("+"), b -> {
			String next = ConfigSchema.stepNumeric(opt, config.raw(opt.key()), 1,
					ConfigSchema.defaultStepSeed(h, opt));
			config.set(opt.key(), next);
			box.setValue(next);
			applyAndSave(h, config, "Saved " + opt.key() + " = " + next);
		}).bounds(curX, y, stepBtnW, 20).tooltip(tip).build());

		if (hasAuto) {
			curX += stepBtnW + gap;
			addRenderableWidget(Button.builder(
					Component.literal("Auto").withStyle(ChatFormatting.AQUA),
					b -> {
						config.set(opt.key(), HConfig.AUTO);
						box.setValue(HConfig.AUTO);
						applyAndSave(h, config, "Saved " + opt.key() + " = auto");
					}).bounds(curX, y, autoBtnW, 20)
					.tooltip(Tooltip.create(Component.literal("Let Hydrogen auto-derive this value from your hardware.")))
					.build());
		}
	}

	private Component formatToggleLabel(Hydrogen h, ConfigSchema.Option opt, String raw) {
		if (opt.kind() == ConfigSchema.Kind.CHOICE) {
			String formatted = raw == null || raw.isEmpty() ? "-" : raw.toUpperCase(Locale.ROOT).replace('_', ' ');
			return Component.literal(formatted).withStyle(ChatFormatting.AQUA);
		}

		if (HConfig.AUTO.equalsIgnoreCase(raw)) {
			String hint = ConfigSchema.effectiveHint(h, opt.key());
			String text = hint.isEmpty() ? "AUTO" : "AUTO (" + trimTo(hint, 16) + ")";
			return Component.literal(text).withStyle(ChatFormatting.AQUA);
		}

		boolean on = Boolean.parseBoolean(raw);
		return on
				? Component.literal("ON").withStyle(ChatFormatting.GREEN)
				: Component.literal("OFF").withStyle(ChatFormatting.RED);
	}

	private Tooltip buildOptionTooltip(Hydrogen h, ConfigSchema.Option opt, String raw) {
		StringBuilder sb = new StringBuilder(opt.description());
		sb.append("\nKey: ").append(opt.key())
				.append(" (default: ").append(HConfig.defaultValue(opt.key())).append(')');

		Feature feat = ConfigSchema.featureForKey(opt.key());

		if (feat != null && !h.compat().allowed(feat)) {
			sb.append("\n[Mod-Conflict Auto-Guard] Disabled by: ").append(h.compat().disableReason(feat));
			sb.append("\nEnable 'Ignore Conflict Guard' in Diagnostics to override.");
		} else if (feat != null && h.compat().ignoreConflictGuard() && h.compat().guardedByMod(feat)) {
			sb.append("\n[Override Active] Overlapping mod detected: ").append(h.compat().rawGuardReason(feat));
		}

		String hint = ConfigSchema.effectiveHint(h, opt.key());

		if (!hint.isEmpty()) {
			sb.append("\nLive effective: ").append(hint);
		} else if (opt.isNumeric()) {
			sb.append(String.format(Locale.ROOT, "\nRange: %s to %s",
					opt.isInteger() ? String.valueOf((int) opt.min()) : String.format(Locale.ROOT, "%.2f", opt.min()),
					opt.isInteger() ? String.valueOf((int) opt.max()) : String.format(Locale.ROOT, "%.2f", opt.max())));
		}

		return Tooltip.create(Component.literal(sb.toString()));
	}

	private static String shortModLabel(String reason) {
		int paren = reason.indexOf('(');
		String base = paren > 0 ? reason.substring(0, paren).trim() : reason.trim();
		int slash = base.indexOf('/');
		return slash > 0 ? base.substring(0, slash).trim() : base;
	}

	protected void applyAndSave(Hydrogen h, HConfig config, String notice) {
		config.save();
		h.syncConflictGuardFlag();
		h.budget().refresh();

		if (!config.bool("drs.enabled")) {
			h.resolution().reset();
		}

		if (!config.bool("governor.cpuThrottle.enabled")) {
			h.cpuThrottle().reset();
		}

		flashNotice(notice);
	}

	protected void flashNotice(String text) {
		this.statusNotice = text;
		this.statusNoticeUntilMs = System.currentTimeMillis() + 4_000L;
	}

	protected boolean isShowingStatusNotice() {
		return statusNotice != null && !statusNotice.isEmpty() && System.currentTimeMillis() < statusNoticeUntilMs;
	}

	/** Compact live telemetry banner shown directly beneath the screen title. */
	protected String liveSummaryLine() {
		Hydrogen h = Hydrogen.get();

		if (h == null) {
			return "Hydrogen core inactive";
		}

		GcStats gs = h.gc().stats();
		Baseline b = h.budget().baseline();

		return switch (activeCategory) {
			case GC -> String.format(Locale.ROOT,
					"GC: %s [%s] | OldGen %d%% (%d/%dMB) | Alloc %.0fMB/s | Worst %.0fms",
					h.gc().collector(), gs.modeNote(), Math.round(gs.oldGenPercent()),
					gs.oldGenUsedMb(), gs.oldGenMaxMb(), gs.allocationRateMbPerSec(), gs.worstPauseMs());
			case CALIBRATION -> String.format(Locale.ROOT,
					"Phase: %s | Baseline: %s | Target: %.2fms",
					h.calibrator().phase().name().toLowerCase(Locale.ROOT),
					b.valid() ? String.format(Locale.ROOT, "p50=%.1fms p95=%.1fms", b.p50Ms(), b.p95Ms()) : "pending",
					h.budget().targetFrameMs());
			case DIAGNOSTICS -> String.format(Locale.ROOT,
					"Hitches: %d (worst %.1fms) | 1%% Low: %.0f FPS | Guard: %d %s",
					h.stutters().totalHitches(), h.stutters().worstHitchMs(),
					h.stats().onePercentLowFps(), h.compat().disabledFeatures().size(),
					h.compat().ignoreConflictGuard() ? "(OVERRIDDEN)" : "guarded");
			default -> String.format(Locale.ROOT,
					"DRS: %d%% | %s/%s | %.0f FPS (1%% low %.0f) | Target: %.1fms",
					Math.round(h.resolution().scale() * 100.0D),
					h.bottleneck().tag(), h.activity().profile().label(),
					h.timeline().fps(), h.stats().onePercentLowFps(), h.budget().targetFrameMs());
		};
	}

	/** Plain-English footer description matching whichever row the mouse is over, or save status. */
	protected String footerLine(int mouseX, int mouseY) {
		for (RowInfo row : visibleRows) {
			if (mouseY >= row.y() && mouseY < row.y() + ROW_HEIGHT) {
				Hydrogen h = Hydrogen.get();
				Feature feat = ConfigSchema.featureForKey(row.option().key());

				if (h != null && feat != null && !h.compat().allowed(feat)) {
					return "[Conflict Guard] Disabled by " + h.compat().disableReason(feat)
							+ " (override in Diagnostics tab)";
				}

				String hint = ConfigSchema.effectiveHint(h, row.option().key());
				String suffix = hint.isEmpty() ? "" : "  [live: " + hint + "]";
				return row.option().description() + suffix;
			}
		}

		if (statusNotice != null && !statusNotice.isEmpty() && System.currentTimeMillis() < statusNoticeUntilMs) {
			return statusNotice;
		}

		return activeCategory.subtitle() + "  (Page " + (page + 1) + "/" + totalPages + " — saves live to config/hydrogen.properties)";
	}

	protected String rowLabelText(RowInfo row) {
		Hydrogen h = Hydrogen.get();
		String label = row.option().label();

		if (h != null && h.config().hasOverride(row.option().key())) {
			label += " *";
		}

		return trimToPixelWidth(label, row.labelWidth());
	}

	protected String trimToPixelWidth(String text, int maxPx) {
		if (text == null || font == null || font.width(text) <= maxPx) {
			return text == null ? "" : text;
		}

		String ellipsis = "...";
		int target = Math.max(12, maxPx - font.width(ellipsis));
		return font.plainSubstrByWidth(text, target) + ellipsis;
	}

	private static String trimTo(String text, int maxChars) {
		return text.length() <= maxChars ? text : text.substring(0, maxChars - 2) + "..";
	}

	@Override
	public void onClose() {
		Hydrogen h = Hydrogen.get();

		if (h != null) {
			h.config().save();
			h.budget().refresh();
		}

		if (minecraft != null) {
			ClientBridge.openScreen(minecraft, parent);
		}
	}
}
