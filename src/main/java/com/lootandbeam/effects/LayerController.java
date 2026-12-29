package com.lootandbeam.effects;

import javax.annotation.Nullable;
import net.runelite.api.Animation;
import net.runelite.api.AnimationController;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.Perspective;
import net.runelite.api.RuneLiteObjectController;
import net.runelite.api.coords.LocalPoint;
import net.runelite.client.callback.ClientThread;
import lombok.Getter;

/**
 * One layer's live object: a {@link RuneLiteObjectController} that holds a lit base model, an optional
 * animation, and the per-tick spin/bob/orbit the user configured.
 *
 * <p>Why a custom controller instead of {@link net.runelite.api.RuneLiteObject}: spin, bob and orbit need a
 * {@code tick} hook, and the base class {@code setLocation} sets x/y/worldView/level but NOT z and does not
 * re-register across world views (only RuneLiteObject's override does both). {@link #place} replicates both.
 *
 * <p>Threading: every method is client-thread only. {@link #getModel} and {@link #tick} run on the render
 * path every frame: they never light or load — the only model they return is the base or the animation
 * scratch model, and the only work they do is integer arithmetic plus {@link AnimationController#tick}
 * (an orbiting layer also builds one {@link LocalPoint} per frame for its ground height lookup).
 *
 * <p>Orbit: a layer with an orbit radius circles the point {@link #place} was given — a tile centre — on a
 * radius up to {@link #MAX_ORBIT_RADIUS} (the wide ring, whose circle runs over the eight neighbouring tiles;
 * the pile ring, 40, stays inside the tile), advancing
 * {@code orbitSpeed} JAU of arc per client tick, signed for direction, from the {@code orbitPhase} it was
 * given (0 = due south of the centre). The phase is what spaces several layers around one tile: three of
 * them at 0, 683 and 1365 chase each other a third of a lap apart. Its orientation while it moves is its
 * heading — the circle's tangent — plus the layer's {@code faceOffset} and NOTHING ELSE. Spin is not
 * applied while it moves (orbit facing wins); bob still is. The ground height is re-read at every new point,
 * so a sloped tile keeps the layer on the ground. With orbitWalk and a walk animation, the animation the
 * layer settles into ({@link #installIdle}) is the walk cycle, always looping, instead of the idle.
 *
 * <p>THE SHARED ORBIT CLOCK: the angle is {@code (orbitPhase + orbitSpeed * (cycle - epoch)) & 2047}, where
 * {@code cycle} is {@link Client#getGameCycle()} read on the client thread as the layer is placed and ticked,
 * and {@code epoch} is the cycle the beam took ONCE when it spawned and hands to every controller it creates.
 * It is deliberately not this object's own tick count: copies that register on different ticks, a copy the
 * client refused for a while and then drew again, or one re-registered after a world-view change would each
 * count from their own zero and the ring would shear (Effect Lab report 2026-09-04, defect 1: 171 degrees of
 * 300). On the shared clock N riders at {@code copyPhase(k)} stay evenly spaced whatever happened to any one
 * of them, and a rider always comes back on its own spoke. Only the ORBIT reads the clock; the walk
 * animation, spin, bob and the exit deadline keep counting this object's own ticks.
 *
 * <p>A radius with {@code orbitSpeed} 0 is a PLACEMENT, not an orbit: the layer stands still at its phase
 * point — deliberately off the tile centre — and behaves in every other way like a layer with no orbit at
 * all. It faces its base orientation, spin turns it, bob lifts it, and it
 * plays its idle rather than its walk cycle. A re-{@link #place} keeps the phase (the clock is shared).
 *
 * <p>Animation policy: an entrance animation (if any) plays once, then hands off to the idle animation via
 * {@code clientThread.invokeLater} — never directly inside {@code onFinished}, which runs while the client
 * is mid-way through ticking its object list (B3). The idle loops, or, for a non-looping recipe, plays
 * once and then deactivates the layer (also deferred, and yielding to an exit that began in between — see
 * {@link #finishOneShot}). On pickup, {@link #exit} plays the recipe's exit
 * animation once and deactivates the layer the same deferred way, with a tick-count deadline so an exit
 * that never finishes cannot keep the layer registered.
 *
 * <p>THE REPEAT (the user's decision of 2026-09-08): a one-shot idle given a {@code repeatCycles} above 0
 * does NOT deactivate when it ends — it HIDES ({@link #isHidden()}: still registered, still ticked, but
 * {@link #getModel} answers null, the same null the client's own {@code Renderable.draw} skips while a
 * model is still streaming) and plays again from frame 0 when the shared clock reaches its next turn. Staying
 * registered is the whole mechanism: the client never ticks an object it has removed, so a layer that
 * deactivated could never bring itself back. The schedule is the beam's grid — {@code epoch + n *
 * repeatCycles}, the first point after the play that just ended began ({@link #nextRepeatCycle}) — and not
 * this object's own tick count, so every copy of one beam strikes on the same cycle however long its
 * animation ran and whichever tick it registered on, exactly as the orbit stays in step. The entrance still
 * plays once, an {@link #exit} still wins (it un-hides and the layer leaves for good), and a walk cycle is
 * untouched: it loops whatever the recipe says, so nothing repeats it.
 */
public class LayerController extends RuneLiteObjectController {
	static final int JAU_MASK = 2047;
	/** Bounds on the exit fallback deadline, in client ticks (20 ms): 0.5 s .. 6 s. */
	static final int MIN_EXIT_TICKS = 25;
	static final int MAX_EXIT_TICKS = 300;
	/**
	 * Largest orbit radius, local units: four tiles out, whose circle runs over the neighbouring tiles of the
	 * centre — all in the same world view, so the layer moves with {@code setLocation} and never re-registers;
	 * the ground height is re-read per point wherever it is. The same number as
	 * {@code BeamLayer.MAX_ORBIT_RADIUS}, which clamps the saved value; {@code ActiveBeamTest} pins the two equal.
	 */
	public static final int MAX_ORBIT_RADIUS = 512;
	/** A quarter turn in JAU: a circle's tangent is its radius direction turned by this much. */
	static final int QUARTER_TURN = 512;

	private final Client client;
	private final ClientThread clientThread;
	private final Model baseModel;
	private final int baseOrientation;
	private final int faceOffset;
	private final int spinSpeed;
	private final int bobAmplitude;
	private final int bobPeriodTicks;
	/**
	 * The orbit radius in use, after the clamp to {@link #MAX_ORBIT_RADIUS}; 0 = the layer stays on its centre.
	 */
	@Getter private final int orbitRadius;
	/** JAU of arc per client tick, signed for direction; meaningful only with a radius above 0. */
	@Getter private final int orbitSpeed;
	/** Where on the circle the layer started, JAU 0..2047 (0 = due south of its centre). */
	@Getter private final int orbitPhase;
	private final boolean orbitWalk;
	/** The game cycle the orbit clock counts from (the class comment): the beam's spawn cycle, or 0. */
	@Getter private final long epoch;

	@Nullable private AnimationController animation;
	private int idleAnimationId = -1;
	private int walkAnimationId = -1;
	/** True while the walk animation, rather than the idle, is what the layer has settled into. */
	@Getter private boolean walking;
	private boolean loop = true;
	private int startPct;
	private boolean idleInstalled;
	/** Client ticks between two plays of a ONE-SHOT idle; 0 = it plays once and the layer deactivates. */
	@Getter private int repeatCycles;
	/**
	 * The animation a repeating one-shot puts back on, kept from {@link #installIdle} so {@link #tick} never has
	 * to load one (this class allocates nothing on the render path). Null unless the layer repeats.
	 */
	@Nullable private Animation restingAnimation;
	/** The game cycle the current (or last) play of a repeating one-shot began on. */
	private long idleStartCycle;
	/** The game cycle the next play is due on while {@link #hidden}; MAX_VALUE when nothing is due. */
	private long nextRepeat = Long.MAX_VALUE;
	/** True between two plays of a repeating one-shot: registered and ticking, drawing nothing. */
	@Getter private boolean hidden;
	private int exitAnimationId = -1;
	private boolean exiting;
	private boolean exitFinished;
	/** Tick count at which the exit fallback fires, or -1 while no exit is playing. */
	private int exitDeadline = -1;
	@Nullable private Runnable onExited;

	@Getter private int baseZ;
	@Getter private int ticks;
	/** The point the last {@link #place} was given — an orbit circles it — or null before any place. */
	@Nullable private LocalPoint centre;
	private int plane;

	/**
	 * The one constructor. {@code ActiveBeam} passes the beam's spawn cycle as the epoch.
	 *
	 * <p>A circle wider than {@link #MAX_ORBIT_RADIUS} may walk the layer off the edge of the loaded scene,
	 * where {@link net.runelite.api.Perspective#getTileHeight} answers 0 and the client draws nothing; nothing
	 * user-facing may ask for one.
	 *
	 * @param baseModel       the lit model (already scaled, translated, recoloured)
	 * @param baseOrientation JAU; masked to 0..2047. The layer's whole draw-time facing when it is not moving
	 *                        on an orbit: the layer's faceOffset
	 * @param faceOffset      the layer's faceOffset ALONE, masked to 0..2047: the only part of the facing that
	 *                        turns a moving layer relative to its heading (the class comment). Pass 0 when
	 *                        there is no orbit
	 * @param spinSpeed       JAU per client tick, 0 = static, negative = the other way; ignored while the
	 *                        layer moves on an orbit, applied as usual when it is parked on one
	 * @param bobAmplitude    local units, 0 = none
	 * @param bobPeriodTicks  client ticks per bob cycle
	 * @param orbitRadius     local units out from the placement point, 0 = the layer sits on it; clamped to
	 *                        0..{@link #MAX_ORBIT_RADIUS}
	 * @param orbitSpeed      JAU of arc per client tick, signed for direction (positive: south → west → north
	 *                        → east, seen from above); 0 = parked at {@code orbitPhase}
	 * @param orbitPhase      where on the circle the layer starts, JAU (0 = due south of the centre); masked
	 *                        to 0..2047
	 * @param orbitWalk       true to loop the walk animation given to
	 *                        {@link #animate} instead of the idle while moving
	 *                        on the orbit
	 * @param epoch           the game cycle ({@link Client#getGameCycle()}) the orbit angle counts from — the
	 *                        SAME number for every copy of one beam, so their spacing is exact whatever tick
	 *                        each registered on (the class comment); 0 puts the layer on the client's
	 *                        absolute clock
	 */
	public LayerController(Client client, ClientThread clientThread, Model baseModel, int baseOrientation,
		int faceOffset, int spinSpeed, int bobAmplitude, int bobPeriodTicks, int orbitRadius, int orbitSpeed,
		int orbitPhase, boolean orbitWalk, long epoch) {
		this.client = client;
		this.clientThread = clientThread;
		this.baseModel = baseModel;
		this.baseOrientation = baseOrientation & JAU_MASK;
		this.faceOffset = faceOffset & JAU_MASK;
		this.spinSpeed = spinSpeed;
		this.bobAmplitude = Math.max(0, bobAmplitude);
		this.bobPeriodTicks = Math.max(1, bobPeriodTicks);
		this.orbitRadius = Math.max(0, Math.min(MAX_ORBIT_RADIUS, orbitRadius));
		this.orbitSpeed = orbitSpeed;
		this.orbitPhase = orbitPhase & JAU_MASK;
		this.orbitWalk = orbitWalk;
		this.epoch = epoch;
		setOrientation(isMoving()
			? orbitFacing(currentAngle(), orbitSpeed, this.faceOffset)
			: this.baseOrientation);
	}

	/**
	 * Where on its circle the layer is NOW, JAU 0..2047, from the shared clock (the class comment). Client
	 * thread: reads {@link Client#getGameCycle()}. A parked layer (speed 0) answers its phase.
	 */
	private int currentAngle() {
		return orbitAngle(orbitPhase, orbitSpeed, client.getGameCycle() - epoch);
	}

	/**
	 * True when this layer travels round its circle — a radius AND a speed. A radius with speed 0 is a
	 * placement off the tile centre, not an orbit: the class comment says what that changes.
	 */
	private boolean isMoving() {
		return orbitRadius > 0 && orbitSpeed != 0;
	}

	/**
	 * Installs the animation, with a walk cycle for an orbiting layer and a REPEAT for a one-shot idle. Client
	 * thread; call before {@link #activate()} (it loads animations, which is allocation this class refuses to do
	 * inside {@code tick}/{@code getModel}).
	 *
	 * @param entranceAnimationId plays once first, or -1
	 * @param idleAnimationId     the looping (or one-shot) animation, or -1 for a static model
	 * @param walkAnimationId     the animation a layer built with orbitWalk loops instead of the idle while it
	 *                            moves on its orbit (the class comment), or -1 for none
	 * @param loop                true to loop the idle; false to play it once, after which the layer either
	 *                            deactivates or, with a repeat, hides until its next turn. A walk cycle loops
	 *                            either way
	 * @param startPct            start offset of the idle (or walk) as a percent of its length
	 *                            ({@link BuiltLayer#startPct}; an overlay copy passes that plus 50). It seeds the
	 *                            FIRST play only: every repeat starts from frame 0, because the gap between two
	 *                            plays is the effect now, not the phase within one
	 * @param repeatCycles        client ticks from one play of a NON-LOOPING idle to the next
	 *                            ({@code BuiltLayer.repeatCycles}); 0 (and anything negative) keeps the old
	 *                            behaviour — the idle plays once and the layer deactivates. Ignored by a looping
	 *                            idle and by a walk cycle, which never end
	 */
	public void animate(int entranceAnimationId, int idleAnimationId, int walkAnimationId, boolean loop,
		int startPct, int repeatCycles) {
		this.idleAnimationId = idleAnimationId;
		this.walkAnimationId = walkAnimationId;
		this.loop = loop;
		this.startPct = startPct;
		this.repeatCycles = Math.max(0, repeatCycles);
		this.idleInstalled = false;
		this.walking = false;
		this.hidden = false;
		this.restingAnimation = null;
		this.nextRepeat = Long.MAX_VALUE;
		if (entranceAnimationId < 0 && idleAnimationId < 0 && !wantsWalk()) {
			animation = null;
			return;
		}
		Animation entrance = entranceAnimationId >= 0 ? client.loadAnimation(entranceAnimationId) : null;
		AnimationController ac = new AnimationController(client, entrance);
		if (entrance != null) {
			// B3: the handoff must not run inside onFinished. AnimationController nulls its animation when
			// onFinished leaves the frame out of range, so the base model shows for at most one frame.
			ac.setOnFinished(c -> clientThread.invokeLater(() -> installIdle(c)));
		} else {
			installIdle(ac);
		}
		animation = ac;
	}

	/** True when this layer moves on an orbit and was asked to play a walk animation while it does. */
	private boolean wantsWalk() {
		return orbitWalk && isMoving() && walkAnimationId >= 0;
	}

	private void installIdle(AnimationController ac) {
		// A handoff queued before exit() was called must not replace the exit animation with the idle.
		if (idleInstalled || exiting) {
			return;
		}
		idleInstalled = true;
		// The animation the layer settles into: the walk cycle while it moves on its orbit (the idle if the
		// client cannot load the walk), otherwise the idle.
		Animation resting = null;
		if (wantsWalk()) {
			resting = client.loadAnimation(walkAnimationId);
			walking = resting != null;
		}
		if (resting == null && idleAnimationId >= 0) {
			resting = client.loadAnimation(idleAnimationId);
		}
		ac.setAnimation(resting);
		if (resting == null) {
			// Nothing to play: getModel falls back to the static base model.
			ac.setOnFinished(AnimationController::loop);
			return;
		}
		if (loop || walking) {
			// A walk cycle loops whatever the recipe says: a one-shot idle plays once, a walk carries on.
			ac.setOnFinished(AnimationController::loop);
		} else {
			// A one-shot: remember what to put back on (and when this play began) in case it repeats, so the
			// repeat never has to load an animation from inside tick().
			restingAnimation = resting;
			idleStartCycle = client.getGameCycle();
			ac.setOnFinished(c -> clientThread.invokeLater(this::finishOneShot));
		}
		int frame = startFrame(resting.getNumFrames(), startPct);
		if (frame > 0) {
			ac.setFrame(frame);
		}
	}

	/** True when a one-shot idle is installed and was given a gap to play again on. */
	private boolean repeating() {
		return repeatCycles > 0 && restingAnimation != null;
	}

	/**
	 * Client thread, always via invokeLater, once a one-shot idle has played out.
	 *
	 * <p>WITH A REPEAT the layer only HIDES: it stays registered, so the client keeps ticking it and
	 * {@link #tick} can put the idle back on at the next point of the beam's grid ({@link #nextRepeatCycle}).
	 * Without one it deactivates, as it always did.
	 *
	 * <p>Either way an {@link #exit} that began between the idle's last frame and this deferred run wins and
	 * this does nothing. The exit then owns the removal (its finishExit or deadline deactivates); pulling the
	 * layer off the scene here would leave that exit waiting on a tick the client never sends to an
	 * unregistered controller, and hiding it would play the exit into an invisible layer.
	 */
	private void finishOneShot() {
		if (exiting) {
			return;
		}
		if (repeating()) {
			hidden = true;
			nextRepeat = nextRepeatCycle(epoch, idleStartCycle, repeatCycles);
			return;
		}
		deactivate();
	}

	/**
	 * Client thread, from {@link #tick} when the shared clock has reached {@link #nextRepeat}: the next play of a
	 * repeating one-shot. The kept animation goes back on — {@link AnimationController#setAnimation} resets it to
	 * frame 0 and keeps the {@code onFinished} that hid the layer, so every play runs the same course — and the
	 * layer is shown again. The start percent is deliberately not re-applied: it phases the FIRST play, while a
	 * repeat is meant to be the whole effect from its beginning.
	 */
	private void showAgain() {
		AnimationController ac = animation;
		hidden = false;
		nextRepeat = Long.MAX_VALUE;
		if (ac == null || restingAnimation == null) {
			return;
		}
		idleStartCycle = client.getGameCycle();
		ac.setAnimation(restingAnimation);
	}

	/** The animation {@link #exit} plays before the layer deactivates; -1 (the default) deactivates at once. */
	public void setExitAnimationId(int exitAnimationId) {
		this.exitAnimationId = exitAnimationId;
	}

	/**
	 * Client thread, from the despawn path — never from {@code tick}, {@code getModel} or an
	 * {@code onFinished}. Plays the exit animation once from its first frame (replacing whatever was playing,
	 * and blocking a still-queued entrance→idle handoff), then deactivates the layer through
	 * {@code clientThread.invokeLater} (B3: onFinished fires while the client is ticking its object list) and
	 * runs {@code onExited}. Without an exit animation, or when the client cannot load it, the layer is
	 * deactivated right here and {@code onExited} is never called. A deadline of {@link #exitTicks} client
	 * ticks (counted in {@link #tick}) deactivates the layer anyway if the animation never reports finished
	 * — a loop, a zero-length sequence, a frame that never advances — so no layer outlives its pickup by
	 * more than {@link #MAX_EXIT_TICKS}. Only the first call does anything, and a layer that is no longer
	 * registered (a one-shot idle already deactivated it) gets no exit at all: the client never ticks an
	 * unregistered controller, so an exit started on one could never finish — the call is terminal, returns
	 * false at once and loads nothing. An orbiting layer keeps circling while its exit plays.
	 *
	 * <p>A REPEATING one-shot waiting in the dark ({@link #isHidden()}) is picked up like any other layer: the
	 * repeat is cancelled and the layer is shown again for its exit, because an exit animation played into a
	 * hidden layer would be an invisible goodbye.
	 *
	 * @param onExited runs on the client thread once the layer has deactivated after its exit
	 * @return true when an exit is now playing and {@code onExited} will follow; false when the layer was
	 *         deactivated immediately, was not registered to begin with, or an earlier call already handled it
	 */
	public boolean exit(@Nullable Runnable onExited) {
		if (exiting) {
			return false;
		}
		exiting = true;
		hidden = false;
		nextRepeat = Long.MAX_VALUE;
		if (!isActive()) {
			// Nothing on the scene to animate: finished before it starts, without loading or deferring anything.
			exitFinished = true;
			return false;
		}
		Animation exit = exitAnimationId >= 0 ? client.loadAnimation(exitAnimationId) : null;
		if (exit == null) {
			exitFinished = true;
			deactivate();
			return false;
		}
		this.onExited = onExited;
		AnimationController ac = animation;
		if (ac == null) {
			// A static layer: give it a controller just for the exit.
			ac = new AnimationController(client, exit);
			animation = ac;
		} else {
			ac.setAnimation(exit);
		}
		walking = false;
		ac.setOnFinished(c -> clientThread.invokeLater(this::finishExit));
		exitDeadline = ticks + exitTicks(animationLength(exit));
		return true;
	}

	/** True from {@link #exit} until the layer has deactivated after its exit animation. */
	public boolean isExiting() {
		return exiting && !exitFinished;
	}

	/** Client thread, always via invokeLater. Idempotent: the animation end and the deadline can both queue it. */
	private void finishExit() {
		if (exitFinished) {
			return;
		}
		exitFinished = true;
		exitDeadline = -1;
		// A remove() may already have cut the exit short; do not unregister twice.
		if (isActive()) {
			deactivate();
		}
		Runnable r = onExited;
		onExited = null;
		if (r != null) {
			r.run();
		}
	}

	/**
	 * Move the layer to a tile. Sets x/y/worldView/level AND z = the tile height (the base class leaves z at
	 * 0), and re-registers when the world view changes (the base class does not). The layer's height offset
	 * is baked into the model at build time, so z stays the tile height and bob offsets around it. An
	 * orbiting layer takes {@code point} as its circle's centre and goes to its current point on that circle
	 * (the angle is kept, like the bob's), with z the ground height there; a parked one goes to its phase
	 * point and stays there.
	 */
	public void place(LocalPoint point, int plane) {
		boolean reregister = isActive() && point.getWorldView() != getWorldView();
		if (reregister) {
			deactivate();
		}
		centre = point;
		this.plane = plane;
		if (orbitRadius > 0) {
			moveAlongOrbit(point);
		} else {
			setLocation(point, plane);
			baseZ = Perspective.getTileHeight(client, point, plane);
			setZ(baseZ - bobOffset(ticks, bobAmplitude, bobPeriodTicks));
		}
		if (reregister) {
			activate();
		}
	}

	/**
	 * Puts a layer with an orbit radius where its circle has it this tick: the point, the ground height there
	 * (re-read every time so a sloped tile keeps it on the ground, the bob on top of that), and — only while
	 * it is moving — its heading as the orientation. A parked layer keeps whatever facing spin and the base
	 * orientation give it, so its rotation is not silently overwritten every frame. The point stays within
	 * one tile of the centre (radius ≤ {@link #MAX_ORBIT_RADIUS}), in the same world view, so no
	 * re-registration is needed — the client finds the tile from the location every frame.
	 */
	private void moveAlongOrbit(LocalPoint orbitCentre) {
		int angle = currentAngle();
		LocalPoint p = orbitCentre.plus(orbitOffsetX(orbitRadius, angle), orbitOffsetY(orbitRadius, angle));
		setLocation(p, plane);
		baseZ = Perspective.getTileHeight(client, p, plane);
		setZ(baseZ - bobOffset(ticks, bobAmplitude, bobPeriodTicks));
		if (orbitSpeed != 0) {
			setOrientation(orbitFacing(angle, orbitSpeed, faceOffset));
		}
	}

	/** Registers with the world view named by the last {@link #place}; call place first. */
	public void activate() {
		client.registerRuneLiteObject(this);
	}

	public void deactivate() {
		client.removeRuneLiteObject(this);
	}

	public boolean isActive() {
		return client.isRuneLiteObjectRegistered(this);
	}

	/** The world view id this layer was placed in (-1 before {@link #place}). */
	public int worldViewId() {
		return getWorldView();
	}

	/**
	 * The game cycle the next play is due on while {@link #isHidden()}; {@code Long.MAX_VALUE} when nothing is
	 * due — a layer that is not hidden, does not repeat, or is on its way out through {@link #exit}.
	 */
	long nextRepeat() {
		return nextRepeat;
	}

	@Nullable public AnimationController getAnimationController() {
		return animation;
	}

	@Override public void tick(int ticksSinceLastFrame) {
		ticks += ticksSinceLastFrame;
		if (isMoving()) {
			// Orbit facing wins over spin (the class comment); the bob rides along inside moveAlongOrbit.
			LocalPoint c = centre;
			if (c != null) {
				moveAlongOrbit(c);
			}
		} else {
			// No orbit, or parked on one: the layer never moves, so spin and bob apply about where place() put it.
			if (spinSpeed != 0) {
				setOrientation(spinOrientation(baseOrientation, spinSpeed, ticks));
			}
			if (bobAmplitude > 0) {
				setZ(baseZ - bobOffset(ticks, bobAmplitude, bobPeriodTicks));
			}
		}
		AnimationController ac = animation;
		if (ac != null) {
			ac.tick(ticksSinceLastFrame);
		}
		if (hidden && client.getGameCycle() >= nextRepeat) {
			// The next turn on the beam's grid: after the animation tick, so the play that starts here begins on
			// its own frame 0 rather than being advanced by the ticks of the frame that woke it.
			showAgain();
		}
		if (exitDeadline >= 0 && ticks >= exitDeadline) {
			// Fallback for an exit that never reports finished: the same deferred removal as the normal path.
			exitDeadline = -1;
			clientThread.invokeLater(this::finishExit);
		}
	}

	@Override public Model getModel() {
		if (hidden) {
			// The dark half of a repeat. Null is what the client's Renderable.draw skips — the same answer a
			// model gives while it is still streaming — so nothing is drawn while the layer stays
			// registered and ticking, which is the only way it can bring itself back. Returning the base model
			// here would leave the un-animated mesh standing on the tile between two strikes.
			return null;
		}
		AnimationController ac = animation;
		if (ac != null && ac.getAnimation() != null) {
			// A shared scratch model: used for this frame only, never cached (Client.applyTransformations).
			return ac.animate(baseModel);
		}
		return baseModel;
	}

	// ---------------------------------------------------------------- pure maths (unit-tested)

	/**
	 * Client ticks to allow an exit animation of {@code lengthTicks} before the fallback removes the layer:
	 * twice its own length (a slow first frame is never cut short), bounded to MIN..MAX; an unknown length
	 * (0 or less) gets the full allowance.
	 */
	static int exitTicks(int lengthTicks) {
		if (lengthTicks <= 0) {
			return MAX_EXIT_TICKS;
		}
		return (int) Math.min(MAX_EXIT_TICKS, Math.max(MIN_EXIT_TICKS, 2L * lengthTicks));
	}

	/**
	 * An animation's length in client ticks, the unit {@link AnimationController#tick} counts in: the duration
	 * for maya animations, the summed frame lengths for classic ones (B3: branch on isMayaAnim before touching
	 * getFrameLengths, which is null for maya). 0 when unknown.
	 */
	static int animationLength(Animation a) {
		if (a.isMayaAnim()) {
			return a.getDuration();
		}
		int[] lengths = a.getFrameLengths();
		if (lengths == null) {
			return 0;
		}
		long sum = 0;
		for (int l : lengths) {
			sum += l;
		}
		return (int) Math.min(Integer.MAX_VALUE, sum);
	}

	/** Orientation after {@code ticks} client ticks of spin, masked to 0..2047 (wrap-safe for negative spin). */
	static int spinOrientation(int baseOrientation, int spinSpeed, int ticks) {
		return (baseOrientation + spinSpeed * ticks) & JAU_MASK;
	}

	/**
	 * Vertical bob displacement in local units (positive = up) after {@code ticks} client ticks: a sine wave
	 * of the given amplitude and period, symmetric around the rest height. Subtract from the tile height to
	 * get z (scene z grows downward).
	 */
	static int bobOffset(int ticks, int amplitude, int periodTicks) {
		if (amplitude <= 0 || periodTicks <= 0) {
			return 0;
		}
		int phase = Math.floorMod(ticks, periodTicks);
		return (int) Math.round(amplitude * Math.sin(2.0 * Math.PI * phase / periodTicks));
	}

	/**
	 * The game cycle the next play of a repeating one-shot is due on: the first point of the beam's own grid —
	 * {@code epoch + n * repeatCycles} — strictly after the cycle the play that just ended BEGAN on.
	 *
	 * <p>Anchored to the epoch and not to the animation's length, for the reason the orbit reads the shared
	 * clock: two layers of one beam (or two beams the lab spawned in one burst) then strike on the same cycle
	 * however long each animation ran, whichever tick each registered on, and however many turns either one has
	 * already taken. A play that overran its own gap is due AT ONCE — the grid point it should have started on
	 * is already in the past — so a long animation on a short gap plays back to back and comes back onto the
	 * grid instead of drifting off it. 0 or less repeats never: nothing is ever due.
	 */
	static long nextRepeatCycle(long epoch, long lastStart, int repeatCycles) {
		if (repeatCycles <= 0) {
			return Long.MAX_VALUE;
		}
		return epoch + (Math.floorDiv(lastStart - epoch, repeatCycles) + 1) * repeatCycles;
	}

	/**
	 * Where on its circle an orbit is {@code elapsed} client ticks after its epoch, in JAU 0..2047: the arc
	 * starts at the phase and grows by the speed every tick (wrap-safe for a negative speed, for a negative
	 * elapsed — a clock read before the epoch — and for the product overflowing, like spin). Two layers whose
	 * phases are 1024 apart are on opposite sides of the circle at every tick, whatever the speed.
	 */
	static int orbitAngle(int orbitPhase, int orbitSpeed, long elapsed) {
		return (int) ((orbitPhase + orbitSpeed * elapsed) & JAU_MASK);
	}

	/**
	 * X (east-west, local units) of the point {@code radius} out from a centre in the direction a model at
	 * orientation {@code angle} faces — south at 0, west at 512, north at 1024, east at 1536
	 * ({@link net.runelite.api.coords.Angle}) — which makes the offset (-r sin a, -r cos a). Perspective's
	 * 16.16 fixed-point tables, rounded to the nearest unit; never larger than the radius in magnitude, so a
	 * radius up to one tile keeps the point within a tile of the centre.
	 */
	static int orbitOffsetX(int radius, int angle) {
		return -scaled(radius, Perspective.SINE[angle & JAU_MASK]);
	}

	/** Y (south-north, local units) of the same point: see {@link #orbitOffsetX}. */
	static int orbitOffsetY(int radius, int angle) {
		return -scaled(radius, Perspective.COSINE[angle & JAU_MASK]);
	}

	/** {@code radius} × a 16.16 fixed-point fraction in -1..1, rounded to the nearest unit (half up). */
	private static int scaled(int radius, int fraction16) {
		return (int) (((long) radius * fraction16 + (1 << 15)) >> 16);
	}

	/**
	 * Orientation of a MOVING orbiting layer at {@code angle} on its circle: its heading — the tangent, i.e.
	 * the radius direction turned a quarter turn the way it travels (+512 while the angle grows, -512 while
	 * it shrinks) — plus the layer's faceOffset, and nothing else. Masked to 0..2047. A parked layer never asks: it keeps its
	 * base orientation, so the {@code orbitSpeed == 0} branch below is only ever the sign convention.
	 */
	static int orbitFacing(int angle, int orbitSpeed, int faceOffset) {
		int heading = angle + (orbitSpeed < 0 ? -QUARTER_TURN : QUARTER_TURN);
		return (heading + faceOffset) & JAU_MASK;
	}

	/**
	 * Animation frame to seek to for a start offset given as a percent of the loop. {@code numFrames} is
	 * keyframes for classic animations and client ticks for maya ones — both are what
	 * {@link AnimationController#setFrame} counts in. Percent wraps instead of overflowing.
	 */
	static int startFrame(int numFrames, int startPct) {
		int pct = Math.floorMod(startPct, 100);
		if (numFrames <= 0 || pct == 0) {
			return 0;
		}
		return (int) (((long) numFrames * pct) / 100);
	}
}
