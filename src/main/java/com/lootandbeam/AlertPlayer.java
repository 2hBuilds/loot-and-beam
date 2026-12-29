package com.lootandbeam;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import javax.inject.Inject;
import net.runelite.client.audio.AudioPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Plays the alert sound on RuneLite's executor: opening an audio device can block, and it can fail. */
final class AlertPlayer {
	/** A preview waits this long, so dragging the volume plays once. */
	static final int PREVIEW_DELAY_MS = 300;

	private static final Logger log = LoggerFactory.getLogger(AlertPlayer.class);

	private final AudioPlayer audio;
	private final ScheduledExecutorService executor;
	/** The preview not yet played, or null. */
	private ScheduledFuture<?> preview;
	private volatile boolean stopped;

	@Inject AlertPlayer(AudioPlayer audio, ScheduledExecutorService executor) {
		this.audio = audio;
		this.executor = executor;
	}

	void start() {
		stopped = false;
	}

	/** Nothing plays from here on, not even what is already queued. */
	void stop() {
		stopped = true;
		cancelPreview();
	}

	void play(AlertSound sound, int volume) {
		executor.execute(() -> playNow(sound, volume));
	}

	/** Plays once after a short wait; a later call replaces one still waiting. */
	synchronized void preview(AlertSound sound, int volume) {
		cancelPreview();
		preview = executor.schedule(() -> playNow(sound, volume), PREVIEW_DELAY_MS, TimeUnit.MILLISECONDS);
	}

	synchronized void cancelPreview() {
		if (preview != null) {
			preview.cancel(false);
			preview = null;
		}
	}

	/** A volume of 1 to 100 as decibels below the file's own level. */
	static float gain(int volume) {
		return (float) (20 * Math.log10(Math.min(volume, 100) / 100.0));
	}

	private void playNow(AlertSound sound, int volume) {
		if (stopped || sound == null || sound.file() == null || volume <= 0) {
			return;
		}
		try {
			audio.play(AlertPlayer.class, sound.file(), gain(volume));
		} catch (Exception e) {
			log.debug("could not play {}", sound.file(), e);
		}
	}
}
