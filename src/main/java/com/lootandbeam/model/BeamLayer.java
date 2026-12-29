package com.lootandbeam.model;

import lombok.EqualsAndHashCode;
import javax.annotation.Nullable;

/**
 * One user-editable layer of a beam: a catalogue effect plus the parameters a player may change. All
 * fields are plain so Gson can persist them; none of them is a cache id (the effect is referenced by its
 * catalogue name).
 *
 * <p>Rings: a layer is a CENTRE PIECE ({@link #orbitRadius} 0) or a RIDER on a ring of its orbit
 * ({@link #MIN_ORBIT_RADIUS}..{@link #MAX_ORBIT_RADIUS}, 128 = one tile) — {@link #normalize} clamps the radius
 * into that range (below it is the centre). {@link #count}
 * draws the layer more than once — ONE lit model, {@code count} registered objects — round the ring
 * ({@link #copyPhase}, {@link #orbitRadius}). With {@link #orbitSpeed} 0 they PARK on their places
 * (a parked orbit is a placement — see {@code LayerController}); with a speed they chase each other round it.
 * Copies of a centre piece all stand on the tile centre. The pile's pool ({@code ObjectBudget}) is
 * spent per registered object, so every copy costs as much as a layer ({@link #objectCost}).
 *
 * <p>WHERE THE COPIES STAND has two forms, and {@link #copyPhase} is the one place that knows both. Without
 * {@link #copyPhases} they FAN OUT evenly from {@link #orbitPhase}, a {@link #count}th of the turn apart — what
 * a layer alone on its ring wants, and what every file saved before the orbit patterns holds. With
 * {@link #copyPhases} the layer carries a place for each copy, written down verbatim: the SLOTS it holds on its
 * lane ({@code OrbitDefinition.Lane.slots}), which is a gapped arrangement the even fan of one layer cannot
 * express (two pets sharing a ring, a pet in three of eight places, an interleave).
 *
 * <p>Draw radii are NOT a layer setting: every ring copy registers with {@link #RIDER_RADIUS} and every centre
 * piece with {@link #CENTRE_RADIUS}, whatever the model's size or scale.
 *
 * <p>{@link #repeatSeconds} is the one field only SOME effects read: a one-shot recipe ({@code
 * EffectRecipe.isOneShot()} — a strike, a column, a burst) played once and left the pile dark for the rest of
 * the drop's life, and since the user's decision of 2026-09-08 it plays again on a timer instead. A looping
 * idle and a walk cycle never end, so the number rides along on their layers unused.
 */
@EqualsAndHashCode
public class BeamLayer {
	/**
	 * Largest {@link #orbitRadius}, local units: four tiles out. The renderer clamps again to its own
	 * {@code LayerController.MAX_ORBIT_RADIUS}, which must hold the same number — {@code ActiveBeamTest} pins the
	 * two equal.
	 */
	public static final int MAX_ORBIT_RADIUS = 512;
	/** Smallest ring radius, local units; a stored radius below it is a centre piece (0). */
	public static final int MIN_ORBIT_RADIUS = 20;
	/**
	 * Largest {@link #orbitSpeed} magnitude, JAU per client tick (64 = a lap every 32 ticks / 0.64 s). The
	 * Effect Lab clamps its {@code orbitspeed=} parameter to the same bound. (The builder offers 0, 4, 8 and
	 * 16 only: 32 strobes and 64 is unusable — report ORBIT 4.)
	 */
	public static final int MAX_ORBIT_SPEED = 64;
	/**
	 * Most copies one layer may draw ({@link #count}): the whole pile's pool ({@code ObjectBudget.POOL}). A rider
	 * is bounded lower by the places of its own ring, and a centre piece stacks its copies on the tile centre.
	 * None of that is a promise that they all appear: {@code ObjectBudget.plan} still trims a beam to the pool.
	 */
	public static final int MAX_COUNT = 60;
	/**
	 * The ring on the pile, local units out from the tile centre.
	 */
	public static final int DEFAULT_RING_RADIUS = 40;
	/**
	 * The pace a ring of copies circles at by default, JAU per client tick (a lap every ~10 s). The builder's
	 * "Slow" ring speed is this same number, and {@code BuilderModelTest} pins the two equal.
	 */
	public static final int DEFAULT_RING_SPEED = 4;
	/**
	 * The draw radius every ring copy registers with, local units — fixed, independent of the model.
	 */
	public static final int RIDER_RADIUS = 20;
	/**
	 * The draw radius a centre piece registers with, local units: inside its own tile.
	 */
	public static final int CENTRE_RADIUS = 60;
	/** Largest {@link #alpha} a layer may ask for: 200 and above blink or destroy authored transparency (report ORBIT 7). */
	public static final int MAX_ALPHA = 180;
	/** {@link #heightOffset} bounds, local units: below -32 sinks into the ground, above 192 leaves the frame (report defect 8). */
	public static final int MIN_HEIGHT_OFFSET = -32;
	public static final int MAX_HEIGHT_OFFSET = 192;
	/** One full turn in JAU: what {@link #copyPhase} divides among the copies, and what a phase wraps at. */
	public static final int FULL_TURN = 2048;
	/**
	 * The gaps a ONE-SHOT effect may repeat on, seconds between one play and the next ({@link #repeatSeconds}):
	 * 0 = play once and stay dark, which is what every one-shot did before 2026-09-08, then 2, 4 and 8 seconds —
	 * the Build tab's row reads "Once | 2 s | 4 s | 8 s". {@link #nearestRepeatSeconds} snaps a stored number
	 * onto this ladder, the same way {@code OrbitDefinition.nearestSpeed} snaps a lane's pace onto its own.
	 */
	public static final int[] REPEAT_SECONDS = {0, 2, 4, 8};

	/** Catalogue entry name (StockEffect.name()). */
	public String effect;
	/** RRGGBB hex, or null to keep the recipe's stock colour. */
	public String color1;
	/** RRGGBB hex for recipes with a secondary group, or null. */
	public String color2;
	/** Percent, 100 = the recipe's base scale. */
	public int scalePct = 100;
	/** Vertical offset in local units (128 = one tile), positive = up; {@link #MIN_HEIGHT_OFFSET}..{@link #MAX_HEIGHT_OFFSET}. */
	public int heightOffset;
	/** Added to the recipe's base rotation, 0..2047 (512 = a quarter turn). */
	public int faceOffset;
	/** JAU per client tick; 0 = static. 8 = one full turn every ~5 s. */
	public int spinSpeed;
	/** Bob amplitude in local units; 0 = none. */
	public int bobAmplitude;
	/** Bob period in client ticks (20 ms each). */
	public int bobPeriodTicks = 50;
	/** 0 (opaque)..{@link #MAX_ALPHA}, or -1 to leave the recipe's default. */
	public int alpha = -1;
	/** Animation start offset as a percent of the loop, 0..99. */
	public int startPct;
	/**
	 * Ring: the layer circles the tile centre at this distance in local units (128 = one tile), facing the
	 * way it travels; 0 = it sits on the centre. After {@link #normalize} either 0 or
	 * {@link #MIN_ORBIT_RADIUS}..{@link #MAX_ORBIT_RADIUS}. While orbiting the facing is the heading
	 * (plus {@link #faceOffset}); {@link #spinSpeed} does not apply.
	 */
	public int orbitRadius;
	/**
	 * Orbit speed in JAU per client tick, signed for direction (positive = south → west → north → east);
	 * 0 = parked at {@link #orbitPhase}. 8 = one lap every ~5 s. -{@link #MAX_ORBIT_SPEED}..+.
	 */
	public int orbitSpeed;
	/**
	 * Where on the circle the layer starts, JAU 0..2047 (0 = due south of the centre, 512 = west, 1024 =
	 * north): the angle is {@code orbitPhase + orbitSpeed * (cycle - epoch)} on the beam's shared clock. This
	 * is what spaces several layers out around one tile — three of them at 0, 683 and 1365 chase each other a
	 * third of a lap apart instead of moving as one clump — and, with {@link #orbitSpeed} 0, it is simply
	 * where the parked layer stands. The copies of one layer space themselves from it ({@link #copyPhase}) unless
	 * {@link #copyPhases} names their places one by one.
	 */
	public int orbitPhase;
	/**
	 * Where EVERY copy stands round the ring, JAU 0..2047, one entry per copy in copy order — for a rider, the
	 * angles of the SLOTS it holds on its lane, in slot order, written down by
	 * {@code OrbitDefinition.Lane.normalize()}. Null, and absent from every file saved before the orbit
	 * patterns existed, means the copies fan out evenly from {@link #orbitPhase} instead. {@link #copyPhase}
	 * reads the array when it is here and falls back to the fan when it is not, so the renderer draws the
	 * arrangement without knowing which form it was given. Entry 0 is {@link #orbitPhase} whenever a lane wrote
	 * it, but nothing depends on that. {@link #normalize} DROPS an array whose length is not the layer's clamped
	 * {@link #count} — an arrangement that does not name every copy says nothing — and masks the entries it keeps.
	 */
	@Nullable public int[] copyPhases;
	/** While moving on its orbit, play the effect's walk animation (if the catalogue entry has one) instead of its idle. */
	public boolean orbitWalk = true;
	/**
	 * How many times the layer is drawn, 1..{@link #MAX_COUNT}: one model, {@code count} objects round the ring
	 * (the class comment). For a RIDER it is not a setting of its own any more — its lane's slot map says how
	 * many places the layer holds, and {@code OrbitDefinition.Lane.normalize()} writes that number here. A file
	 * saved before copies existed reads as 1 (the field default).
	 */
	public int count = 1;
	/**
	 * Seconds between one play of a ONE-SHOT effect and the next; 0 = it plays once and then goes dark for good.
	 * ONLY a recipe that does not loop ({@code EffectRecipe.isOneShot()}) reads it — a looping idle and a walk
	 * cycle never end, so nothing repeats them — and {@code StockEffect.defaultLayer()} seeds a one-shot at
	 * {@code StockEffect.ONE_SHOT_REPEAT_SECONDS} and everything else at 0. {@link #normalize} snaps it onto
	 * {@link #REPEAT_SECONDS}; the renderer turns it into client ticks ({@code LayerBuilder.repeatCycles}) and
	 * counts them on the beam's shared clock, so two copies of one preset strike together. Absent from every
	 * file saved before 2026-09-08, which reads as the field default 0 — exactly the old behaviour.
	 */
	public int repeatSeconds;
	public boolean enabled = true;

	public BeamLayer() {
	}

	public BeamLayer(String effect) {
		this.effect = effect;
	}

	public BeamLayer copy() {
		BeamLayer l = new BeamLayer(effect);
		l.color1 = color1;
		l.color2 = color2;
		l.scalePct = scalePct;
		l.heightOffset = heightOffset;
		l.faceOffset = faceOffset;
		l.spinSpeed = spinSpeed;
		l.bobAmplitude = bobAmplitude;
		l.bobPeriodTicks = bobPeriodTicks;
		l.alpha = alpha;
		l.startPct = startPct;
		l.orbitRadius = orbitRadius;
		l.orbitSpeed = orbitSpeed;
		l.orbitPhase = orbitPhase;
		l.copyPhases = copyPhases == null ? null : copyPhases.clone();
		l.orbitWalk = orbitWalk;
		l.count = count;
		l.repeatSeconds = repeatSeconds;
		l.enabled = enabled;
		return l;
	}

	/**
	 * Clamp every numeric field into its legal range (after loading from disk or editing). The orbit radius
	 * is the centre (0) below {@link #MIN_ORBIT_RADIUS} and clamped to {@link #MAX_ORBIT_RADIUS} above it.
	 *
	 * <p>{@link #copyPhases} is the one field that can be DROPPED here rather than clamped: an array that does not
	 * hold exactly one place per copy names nothing the renderer could draw (a hand-edited file, or a count changed
	 * without dealing the lane again), so the layer goes back to the even fan; an array of the right length has
	 * each of its entries masked into 0..2047 like any other phase.
	 *
	 * <p>{@link #repeatSeconds} SNAPS like the radius rather than clamping: onto the ladder
	 * {@link #nearestRepeatSeconds} picks from, so the only gaps a beam can ever repeat on are the four the row
	 * offers.
	 */
	public void normalize() {
		scalePct = Math.max(5, Math.min(1000, scalePct));
		heightOffset = Math.max(MIN_HEIGHT_OFFSET, Math.min(MAX_HEIGHT_OFFSET, heightOffset));
		faceOffset = faceOffset & 2047;
		spinSpeed = Math.max(-64, Math.min(64, spinSpeed));
		bobAmplitude = Math.max(0, Math.min(512, bobAmplitude));
		bobPeriodTicks = Math.max(5, Math.min(500, bobPeriodTicks));
		alpha = alpha < 0 ? -1 : Math.min(MAX_ALPHA, alpha);
		startPct = Math.floorMod(startPct, 100);
		orbitRadius = orbitRadius < MIN_ORBIT_RADIUS ? 0 : Math.min(MAX_ORBIT_RADIUS, orbitRadius);
		orbitSpeed = Math.max(-MAX_ORBIT_SPEED, Math.min(MAX_ORBIT_SPEED, orbitSpeed));
		orbitPhase = orbitPhase & 2047;
		count = clampCount(count);
		repeatSeconds = nearestRepeatSeconds(repeatSeconds);
		if (copyPhases != null) {
			if (copyPhases.length != count) {
				copyPhases = null;
			} else {
				for (int k = 0; k < copyPhases.length; k++) {
					copyPhases[k] = copyPhases[k] & 2047;
				}
			}
		}
	}

	// ---------------------------------------------------------------- copies (shared by the renderer and the builder)

	/**
	 * Registered objects this layer costs when it is drawn: one per copy, two per copy when the effect draws a
	 * half-cycle overlay behind each ({@code EffectRecipe.halfCycleOverlay}). The count is clamped as
	 * {@link #normalize} would clamp it, so an unnormalized layer from disk never reads as free.
	 *
	 * @param halfCycleOverlay the effect's recipe flag
	 */
	public int objectCost(boolean halfCycleOverlay) {
		return clampCount(count) * (halfCycleOverlay ? 2 : 1);
	}

	/**
	 * True for a rider: the layer circles the tile centre at {@link #orbitRadius} (at least
	 * {@link #MIN_ORBIT_RADIUS}). A centre piece (radius 0) is false - its copies all park on the centre. The plan
	 * ({@code ObjectBudget}) and the renderer classify a layer by this and nothing else.
	 */
	public boolean onRing() {
		return orbitRadius >= MIN_ORBIT_RADIUS;
	}

	/**
	 * Where on the ring copy {@code k} (0-based) starts, JAU 0..2047 — the one reading of the two forms above, and
	 * what the renderer registers every copy at ({@code ActiveBeam}) and the budget places it by
	 * ({@code ObjectBudget}):
	 * <ul>
	 * <li>{@link #copyPhases} holds a place for copy {@code k}: that place, masked into 0..2047. The lane dealt it,
	 * so a pattern that interleaves two layers reaches the screen exactly as dealt.</li>
	 * <li>otherwise the EVEN FAN from {@link #orbitPhase}: {@code k} times a {@link #count}th of the turn, by
	 * integer division — {@code (orbitPhase + k * 2048 / count) & 2047} — so three copies sit at the phase, +682
	 * and +1365, evenly spaced whether they park or move.</li>
	 * </ul>
	 * A {@code k} the array does not reach (past its end, or negative) falls back to the fan, so a stale array can
	 * never leave a copy without a place.
	 */
	public int copyPhase(int k) {
		if (copyPhases != null && k >= 0 && k < copyPhases.length) {
			return copyPhases[k] & (FULL_TURN - 1);
		}
		return (orbitPhase + k * FULL_TURN / clampCount(count)) & (FULL_TURN - 1);
	}

	private static int clampCount(int count) {
		return Math.max(1, Math.min(MAX_COUNT, count));
	}

	/**
	 * The entry of {@link #REPEAT_SECONDS} nearest {@code seconds} — what {@link #normalize} snaps
	 * {@link #repeatSeconds} onto and what the renderer reads before it counts any cycles, so no hand-edited
	 * file can ask for a gap the row does not offer. Anything negative is 0 (play once), anything above the
	 * ladder is its longest gap, and a value exactly between two entries takes the SHORTER one — the same
	 * arithmetic, and the same tie, as {@code OrbitDefinition.nearestSpeed}.
	 */
	public static int nearestRepeatSeconds(int seconds) {
		if (seconds <= 0) {
			return 0;
		}
		int best = REPEAT_SECONDS[0];
		long bestGap = Math.abs((long) seconds - REPEAT_SECONDS[0]);
		for (int s : REPEAT_SECONDS) {
			long gap = Math.abs((long) seconds - s);
			if (gap < bestGap) {
				bestGap = gap;
				best = s;
			}
		}
		return best;
	}
}
