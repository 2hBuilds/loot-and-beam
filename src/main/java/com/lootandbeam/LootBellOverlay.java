package com.lootandbeam;

import com.lootandbeam.lookup.utils.Constants;
import com.lootandbeam.ui.MarkButtons;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.Point;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.BackgroundComponent;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;

/**
 * The bell on screen: gold while an item of yours with its bell on lies on the ground, with two soft glows when it
 * drops. It reads the tiles themselves every tick, so a pickup or a despawn needs no bookkeeping. Client thread only.
 */
class LootBellOverlay extends Overlay {
	static final int SIZE = 32;
	private static final int GLOWS = 2;
	private static final long GLOW_NANOS = 1_200_000_000L;

	private final Client client;
	private final LootAndBeamConfig config;
	private final TooltipManager tooltips;
	private final BackgroundComponent box = new BackgroundComponent();
	/** Every tile one of your items landed on, until it is empty. */
	private final Set<Tile> tiles = new LinkedHashSet<>();
	/** The names of the items with their bell on that lie there now. */
	private final Set<String> down = new LinkedHashSet<>();
	private long glowStart = System.nanoTime() - GLOWS * GLOW_NANOS;

	@Inject LootBellOverlay(LootAndBeamPlugin plugin, Client client, LootAndBeamConfig config, TooltipManager tooltips) {
		super(plugin);
		this.client = client;
		this.config = config;
		this.tooltips = tooltips;
		box.setRectangle(new Rectangle(SIZE, SIZE));
		setPosition(OverlayPosition.TOP_RIGHT);
		addMenuEntry(MenuAction.RUNELITE_OVERLAY_CONFIG, OverlayManager.OPTION_CONFIGURE, Constants.PLUGIN_NAME);
	}

	void landed(Tile tile) {
		tiles.add(tile);
	}

	/** @param alertName the item's name when it is yours and its bell is on, else null */
	void tick(Function<TileItem, String> alertName) {
		down.clear();
		tiles.removeIf(tile -> {
			List<TileItem> items = tile.getGroundItems();
			if (items == null || items.isEmpty()) {
				return true;
			}
			for (TileItem item : items) {
				String name = alertName.apply(item);
				if (name != null) {
					down.add(name);
				}
			}
			return false;
		});
	}

	void glow() {
		glowStart = System.nanoTime();
	}

	/** The scene is gone, and its tiles with it. */
	void clear() {
		tiles.clear();
		down.clear();
	}

	void dropWorldView(int id) {
		tiles.removeIf(tile -> tile.getLocalLocation().getWorldView() == id);
	}

	/** How strong the glow is this long after the drop, 0 to 1: it swells and fades twice, then stays 0. */
	static double glowAt(long nanos) {
		return nanos < 0 || nanos >= GLOWS * GLOW_NANOS ? 0 : Math.pow(Math.sin(Math.PI * nanos / GLOW_NANOS), 2);
	}

	@Override public Dimension render(Graphics2D g) {
		LootAndBeamConfig.AlertBell when = config.alertBell();
		boolean on = !down.isEmpty();
		if (when == LootAndBeamConfig.AlertBell.NEVER || !on && when != LootAndBeamConfig.AlertBell.ALWAYS) {
			return null;
		}
		box.render(g);
		if (on) {
			g.setColor(new Color(255, 200, 61, (int) (150 * glowAt(System.nanoTime() - glowStart))));
			g.fillRect(0, 0, SIZE, SIZE);
			Point mouse = client.getMouseCanvasPosition();
			if (getBounds().contains(mouse.getX(), mouse.getY())) {
				tooltips.add(new Tooltip(String.join("</br>", down)));
			}
		}
		Graphics2D bell = (Graphics2D) g.create();
		bell.translate(4, 4);
		bell.scale(2, 2);
		MarkButtons.paintBell(bell, on);
		bell.dispose();
		return new Dimension(SIZE, SIZE);
	}
}
