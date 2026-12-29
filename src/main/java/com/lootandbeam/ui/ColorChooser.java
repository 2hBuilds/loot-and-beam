package com.lootandbeam.ui;

import java.awt.Color;
import java.awt.Component;
import java.awt.Window;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import javax.swing.JColorChooser;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.components.colorpicker.ColorPickerManager;
import net.runelite.client.ui.components.colorpicker.RuneliteColorPicker;

/**
 * Opens a colour picker for the builder. With a {@link ColorPickerManager} (an injectable RuneLite singleton
 * the plugin may hand to the panel) this is RuneLite's own modeless picker, which reports every change live
 * so the preview follows the drag; without one it falls back to Swing's modal {@link JColorChooser}, which
 * reports once on OK. Both paths call {@code onChange} on the EDT with an opaque colour.
 */
final class ColorChooser {
	@Nullable private final ColorPickerManager manager;

	ColorChooser(@Nullable ColorPickerManager manager) {
		this.manager = manager;
	}

	/**
	 * @param onChange every colour change (live picker) or the final choice (fallback); never called on cancel
	 * @param onClose  when the picker closes, with the final colour (may equal the initial one)
	 */
	void pick(Component owner, @Nullable Color initial, String title, Consumer<Color> onChange, Consumer<Color> onClose) {
		Color start = initial == null ? Color.WHITE : initial;
		if (manager != null) {
			Window window = SwingUtilities.windowForComponent(owner);
			RuneliteColorPicker picker = manager.create(window, start, title, true);
			picker.setLocationRelativeTo(owner);
			picker.setOnColorChange(c -> onChange.accept(opaque(c)));
			picker.setOnClose(c -> onClose.accept(opaque(c)));
			picker.setVisible(true);
			return;
		}
		Color chosen = JColorChooser.showDialog(owner, title, start);
		if (chosen != null) {
			onChange.accept(opaque(chosen));
			onClose.accept(opaque(chosen));
		} else {
			onClose.accept(start);
		}
	}

	private static Color opaque(Color c) {
		return c == null ? Color.WHITE : new Color(c.getRed(), c.getGreen(), c.getBlue());
	}
}
