package com.lootandbeam;

import com.lootandbeam.lookup.utils.Constants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Insets;
import java.awt.event.MouseEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.swing.AbstractButton;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JSlider;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;

/**
 * The settings menu and the support pair that opens it (the Discord mark beside the settings icon). In order: the
 * header, the two beam switches, the alert sound submenu with its volume row, when a monster's menu has "Lookup
 * Drops", the sidebar icon submenu, then the OK row. Ticks and radio rows
 * never close the menu, and every opening reads the settings afresh. It only writes settings: the plugin's
 * ConfigChanged handler acts on them, so a sound picked here plays once, as one picked on RuneLite's page does.
 */
final class SettingsMenu {
	static final String GITHUB_URL = "https://github.com/2hBuilds/loot-and-beam";
	static final String SHOW_BEAMS_TEXT = "Show loot beams";
	static final String OWN_DROPS_TEXT = "Own drops only";
	static final String ALERT_TITLE = "Alert sound";
	static final String BELL_TITLE = "Bell on screen";
	static final String LOOKUP_TITLE = "Lookup Drops";
	static final String VOLUME_TEXT = "Volume";
	static final String PLAY_TEXT = "Play";
	static final String RESET_TEXT = "Reset to default";
	static final String OK_TEXT = "OK";

	private static final int ICON_SIZE = 12;
	/** A press on the settings icon this soon after the menu closed is the press that closed it, not a new open. */
	private static final long REOPEN_GUARD_NANOS = 250_000_000L;

	private final LootAndBeamConfig config;
	private final BiConsumer<String, Object> write;
	private final Runnable reset;
	private final Runnable play;
	private final SupportLinks support;
	private final JPopupMenu menu = new JPopupMenu();
	private final JCheckBoxMenuItem showBeams;
	private final JCheckBoxMenuItem ownDrops;
	private final Choice<AlertSound> alertMenu;
	private final Choice<LootAndBeamConfig.AlertBell> bellMenu;
	private final Choice<LootAndBeamConfig.RightClickMenuOption> lookupMenu;
	private final JSlider volume = new JSlider(0, 100);
	private final JLabel volumeNow = new JLabel();
	private final SidebarIconMenu<LootAndBeamConfig.SidebarIcon> iconMenu;
	private final JPanel supportPair;
	private long closedAtNanos = System.nanoTime() - 2 * REOPEN_GUARD_NANOS;

	/**
	 * @param config read each time the menu opens
	 * @param write writes one setting of the plugin's group
	 * @param reset what "Reset to default" does
	 * @param play plays the alert sound as it is set
	 * @param browser what a pressed link hands its address to
	 */
	SettingsMenu(LootAndBeamConfig config, BiConsumer<String, Object> write, Runnable reset,
		Runnable play, Consumer<String> browser) {
		this.config = config;
		this.write = write;
		this.reset = reset;
		this.play = play;
		this.support = new SupportLinks(Constants.PLUGIN_NAME, Version.CURRENT, GITHUB_URL, browser, this::close);
		this.showBeams = tick(SHOW_BEAMS_TEXT, "enableBeams");
		this.ownDrops = tick(OWN_DROPS_TEXT, "ownDropsOnly");
		this.iconMenu = new SidebarIconMenu<>(LootAndBeamConfig.SidebarIcon.values(), NavIcon::create,
			icon -> write.accept(LootAndBeamConfig.SIDEBAR_ICON, icon));
		this.alertMenu = new Choice<>(ALERT_TITLE, "alertSound", AlertSound.values());
		this.bellMenu = new Choice<>(BELL_TITLE, "alertBell", LootAndBeamConfig.AlertBell.values());
		this.lookupMenu = new Choice<>(LOOKUP_TITLE, "rightClickMenuOption",
			LootAndBeamConfig.RightClickMenuOption.values());
		buildMenu();
		this.supportPair = support.supportPair(settingsIcon());
	}

	/** The Discord mark and the settings icon, for the panel to place. */
	JComponent supportPair() {
		return supportPair;
	}

	/** Takes the menu down: OK, a link, a button swap or shutDown. */
	void close() {
		menu.setVisible(false);
	}

	/** Every row shows the setting as it is now. */
	private void refresh() {
		showBeams.setSelected(config.enableBeams());
		ownDrops.setSelected(config.ownDropsOnly());
		alertMenu.show(config.alertSound());
		bellMenu.show(config.alertBell());
		lookupMenu.show(config.rightClickMenuOption());
		volume.setValue(config.alertVolume());
		// a value the slider already stands on tells no listener
		volumeNow.setText(volume.getValue() + "%");
		iconMenu.select(config.sidebarIcon());
	}

	private void buildMenu() {
		menu.setBorder(new EmptyBorder(5, 5, 5, 5));
		menu.add(support.header());
		menu.addSeparator();
		menu.add(showBeams);
		menu.add(ownDrops);
		menu.addSeparator();
		menu.add(alertMenu);
		menu.add(volumeRow());
		menu.add(bellMenu);
		menu.add(lookupMenu);
		menu.add(iconMenu);
		menu.addSeparator();
		menu.add(okRow());
		menu.addPopupMenuListener(new PopupMenuListener() {
			@Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
				refresh();
			}

			@Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) {
				closedAtNanos = System.nanoTime();
			}

			@Override public void popupMenuCanceled(PopupMenuEvent e) {
				closedAtNanos = System.nanoTime();
			}
		});
	}

	private JCheckBoxMenuItem tick(String text, String key) {
		Tick item = new Tick(text);
		item.addActionListener(e -> write.accept(key, item.isSelected()));
		return item;
	}

	/** The alert volume: a slider that writes where it is let go, its value, and "Play" to hear it. */
	private JPanel volumeRow() {
		JLabel name = new JLabel(VOLUME_TEXT);
		name.setFont(menuFont());
		volumeNow.setFont(menuFont());
		volumeNow.setText("100%");
		volumeNow.setPreferredSize(volumeNow.getPreferredSize());
		volume.setOpaque(false);
		volume.setFocusable(false);
		volume.setPreferredSize(new Dimension(72, 20));
		volume.addChangeListener(e -> {
			int now = volume.getValue();
			volumeNow.setText(now + "%");
			// refresh() shows the setting itself, so it never writes; nor does a drag before it ends
			if (!volume.getValueIsAdjusting() && now != config.alertVolume()) {
				write.accept("alertVolume", now);
			}
		});
		JButton playButton = button(PLAY_TEXT);
		playButton.setMargin(new Insets(2, 4, 2, 4));
		playButton.setPreferredSize(new Dimension(46, playButton.getPreferredSize().height));
		playButton.addActionListener(e -> play.run());
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		row.setBorder(new EmptyBorder(2, 6, 2, 6));
		JPanel right = new JPanel(new BorderLayout(6, 0));
		right.setOpaque(false);
		right.add(volumeNow, BorderLayout.CENTER);
		right.add(playButton, BorderLayout.EAST);
		row.add(name, BorderLayout.WEST);
		row.add(volume, BorderLayout.CENTER);
		row.add(right, BorderLayout.EAST);
		return row;
	}

	/** The last row: "Reset to default" at its left, "OK" at its right. */
	private JPanel okRow() {
		JPanel row = new JPanel();
		row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
		row.setOpaque(false);
		row.setBorder(new EmptyBorder(2, 6, 2, 6));
		JButton resetButton = button(RESET_TEXT);
		resetButton.addActionListener(e -> {
			reset.run();
			refresh();
		});
		JButton ok = button(OK_TEXT);
		ok.addActionListener(e -> close());
		row.add(resetButton);
		row.add(Box.createHorizontalGlue());
		row.add(ok);
		return row;
	}

	/** The settings icon: grey at rest, orange under the mouse; a press opens the menu under it, or closes it. */
	private JLabel settingsIcon() {
		JLabel[] self = new JLabel[1];
		self[0] = SupportLinks.namedIconButton(GearGlyph.icon(ICON_SIZE, ColorScheme.LIGHT_GRAY_COLOR),
			GearGlyph.icon(ICON_SIZE, ColorScheme.BRAND_ORANGE), SupportLinks.SETTINGS_TIP, () -> open(self[0]));
		self[0].setBorder(SupportLinks.iconBorder());
		return self[0];
	}

	private void open(JLabel anchor) {
		if (!anchor.isShowing() || System.nanoTime() - closedAtNanos < REOPEN_GUARD_NANOS) {
			return;
		}
		menu.show(anchor, 0, anchor.getHeight());
	}

	private static JButton button(String text) {
		JButton button = new JButton(text);
		button.setFont(menuFont());
		button.setFocusable(false);
		button.setMaximumSize(button.getPreferredSize());
		return button;
	}

	private static Font menuFont() {
		return FontManager.getDefaultFont().deriveFont(12f);
	}

	/**
	 * Takes the release over a row itself, so a click never closes the menu: a left release clicks the row, any
	 * other button's does nothing. False when the event is Swing's to handle.
	 */
	private static boolean held(AbstractButton item, MouseEvent e) {
		if (e.getID() != MouseEvent.MOUSE_RELEASED || !item.contains(e.getPoint())) {
			return false;
		}
		if (SwingUtilities.isLeftMouseButton(e)) {
			item.doClick(0);
			// the click leaves the row un-armed; arming it again keeps its highlight under the mouse
			item.getModel().setArmed(true);
		}
		e.consume();
		return true;
	}

	/** A submenu that picks one value of a setting; its own row names the value picked. */
	private final class Choice<E> extends JMenu {
		private final String title;
		private final Map<E, Radio> rows = new HashMap<>();

		Choice(String title, String key, E[] values) {
			this.title = title;
			setFont(menuFont());
			ButtonGroup group = new ButtonGroup();
			for (E value : values) {
				Radio row = new Radio(value.toString());
				row.addActionListener(e -> {
					show(value);
					write.accept(key, value);
				});
				group.add(row);
				rows.put(value, row);
				add(row);
			}
		}

		void show(E value) {
			setText(title + ": " + value);
			rows.get(value).setSelected(true);
		}
	}

	private static final class Tick extends JCheckBoxMenuItem {
		Tick(String text) {
			super(text);
			setFont(menuFont());
			setForeground(Color.WHITE);
		}

		@Override protected void processMouseEvent(MouseEvent e) {
			if (!held(this, e)) {
				super.processMouseEvent(e);
			}
		}
	}

	private static final class Radio extends JRadioButtonMenuItem {
		Radio(String text) {
			super(text);
			setFont(menuFont());
			setForeground(Color.WHITE);
		}

		@Override protected void processMouseEvent(MouseEvent e) {
			if (!held(this, e)) {
				super.processMouseEvent(e);
			}
		}
	}
}
