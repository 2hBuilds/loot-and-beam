package com.lootandbeam;

import javax.annotation.Nullable;

/** The drop alert sounds, five gentle ones and eight triumphant ones. {@code tools/make-alert-sounds.py} makes the files; profiles store the constant names. */
public enum AlertSound {
	SOFT_PIANO("Soft piano", "soft-piano"),
	CLASSICAL_GUITAR("Classical guitar", "classical-guitar"),
	CHIMES("Chimes", "chimes"),
	MUSIC_BOX("Music box", "music-box"),
	HARP("Harp", "harp"),
	LEVEL_UP("Level up", "level-up"),
	FANFARE("Fanfare", "fanfare"),
	EPIC_DROP("Epic drop", "epic-drop"),
	KA_CHING("Ka-ching", "ka-ching"),
	TREASURE("Treasure", "treasure"),
	JACKPOT("Jackpot", "jackpot"),
	CHOIR("Choir", "choir"),
	RETRO_WIN("Retro win", "retro-win"),
	OFF("Off", null);

	private final String label;
	private final String file;

	AlertSound(String label, @Nullable String file) {
		this.label = label;
		this.file = file == null ? null : "alerts/" + file + ".wav";
	}

	/** The resource, relative to this package; null for {@link #OFF}. */
	@Nullable String file() {
		return file;
	}

	@Override public String toString() {
		return label;
	}
}
