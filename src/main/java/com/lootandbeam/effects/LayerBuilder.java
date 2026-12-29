package com.lootandbeam.effects;

import com.lootandbeam.model.BeamLayer;
import com.lootandbeam.model.EffectRecipe;
import java.util.Arrays;
import javax.annotation.Nullable;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.JagexColor;
import net.runelite.api.Model;
import net.runelite.api.ModelData;
import net.runelite.api.NPCComposition;
import net.runelite.client.game.ItemManager;

/**
 * Turns one (recipe, layer) pair into a lit {@link Model}. A port of the Effect Lab engine's
 * {@code buildModel}: the same source walks, the same clone-before-mutate
 * discipline, the same lighting call. Pure helpers (cache decoders, colour maths, array recolours) are
 * package-private statics so they can be unit-tested without a client.
 *
 * <p>Client thread only: every {@code client.*} and {@code itemManager.*} call here reads game state.
 * {@link #build} returns null while any needed model is still streaming from the cache; the caller retries
 * on a later client tick. It throws {@link IllegalArgumentException} for input that can never build (a
 * source id without a definition, a DROPPED_ITEM layer with no item), which the caller treats as "skip".
 *
 * <p>Pipeline, in order: source model(s) → {@code cloneColors} → source recolours/retextures → baked
 * recolours → (snapshot of the palette every group list refers to) → hidden groups (transparency 254) and
 * alpha → primary/secondary colour → scale, then the recipe translate, the layer height and the animation's
 * dip compensation ({@link #groundLift}) in one {@code translate} ({@code cloneVertices}) → {@code light}.
 * The animation start offset the recipe and layer agree on rides along in the result
 * ({@link #startPercent}).
 */
public final class LayerBuilder {
	static final int ITEM_ARCHIVE = 10;
	/** Face transparency byte that hides a face (B6: 254 is what the shipped hub plugin uses). */
	static final byte HIDE_FACE = (byte) 254;
	/** Highest graded alpha; 253+ are hide markers inside the GPU blend (B5). */
	static final int MAX_GRADED_ALPHA = 252;
	static final int JAU_MASK = 2047;
	static final int SCALE_ONE = 128;
	/**
	 * Client ticks (game cycles) in one second: each is 20 ms, so 50 of them — the number that turns a layer's
	 * {@code repeatSeconds} into the cycles {@code LayerController} counts on the beam's shared clock. The same
	 * unit {@code LayerController.MIN_EXIT_TICKS} (25 = half a second) is written in.
	 */
	static final int CYCLES_PER_SECOND = 50;

	private LayerBuilder() {
	}

	/**
	 * Build the lit model for one layer.
	 *
	 * @param droppedItemId the ground item's id for {@code DROPPED_ITEM} recipes (any id is canonicalized),
	 *                      ignored by every other source kind; pass -1 when there is no item
	 * @return the built layer, or null while a needed model is still streaming (retry next client tick)
	 * @throws IllegalArgumentException when the recipe can never build (no definition for its id, no item)
	 */
	@Nullable public static BuiltLayer build(Client client, ItemManager itemManager, EffectRecipe recipe, BeamLayer layer,
		int droppedItemId) {
		ModelData md;
		short[] findColors = null;
		short[] replaceColors = null;
		short[] findTextures = null;
		short[] replaceTextures = null;
		int sourceScaleX = SCALE_ONE;
		int sourceScaleY = SCALE_ONE;
		int sourceScaleZ = SCALE_ONE;
		int sourceAmbient = 0;
		int sourceContrast = 0;

		switch (recipe.sourceKind) {
			case MODEL: {
				if (recipe.sourceIds.length == 0) {
					throw new IllegalArgumentException("MODEL recipe has no model ids");
				}
				md = loadAll(client, recipe.sourceIds);
				if (md == null) {
					return null;
				}
				break;
			}
			case NPC: {
				if (recipe.sourceIds.length == 0) {
					throw new IllegalArgumentException("NPC recipe has no npc id");
				}
				int npcId = recipe.sourceIds[0];
				NPCComposition c = client.getNpcDefinition(npcId);
				if (c == null) {
					throw new IllegalArgumentException("no NPC definition for id " + npcId);
				}
				// transform() throws NPE when getConfigs() is null (NPCComposition javadoc), so gate on it.
				if (c.getConfigs() != null) {
					NPCComposition t = c.transform();
					if (t != null) {
						c = t;
					}
				}
				int[] ids = c.getModels();
				if (ids == null || ids.length == 0) {
					throw new IllegalArgumentException("NPC " + npcId + " (" + c.getName() + ") has no models");
				}
				md = loadAll(client, ids);
				if (md == null) {
					return null;
				}
				findColors = c.getColorToReplace();
				replaceColors = c.getColorToReplaceWith();
				sourceScaleX = c.getWidthScale();
				sourceScaleY = c.getHeightScale();
				sourceScaleZ = c.getWidthScale();
				break;
			}
			case DROPPED_ITEM: {
				if (droppedItemId < 0) {
					throw new IllegalArgumentException("DROPPED_ITEM layer needs an item id");
				}
				int canon = itemManager.canonicalize(droppedItemId);
				ItemComposition ic = itemManager.getItemComposition(canon);
				md = client.loadModelData(ic.getInventoryModel());
				if (md == null) {
					return null;
				}
				findColors = ic.getColorToReplace();
				replaceColors = ic.getColorToReplaceWith();
				findTextures = ic.getTextureToReplace();
				replaceTextures = ic.getTextureToReplaceWith();
				sourceAmbient = ic.getAmbient();
				sourceContrast = ic.getContrast();
				// ItemComposition does not expose resizeX/Y/Z; the client applies them before lighting, so read
				// them from the config archive the same way the cache module's ItemLoader does.
				ItemResize resize = decodeItemResize(client.getIndexConfig().loadData(ITEM_ARCHIVE, canon));
				sourceScaleX = resize.x;
				sourceScaleY = resize.y;
				sourceScaleZ = resize.z;
				break;
			}
			default:
				throw new IllegalArgumentException("unknown source kind " + recipe.sourceKind);
		}

		// Always work on our own colour array: loadModelData shares arrays with the live scene.
		md = md.cloneColors();

		if (findColors != null && replaceColors != null) {
			for (int i = 0; i < Math.min(findColors.length, replaceColors.length); i++) {
				md.recolor(findColors[i], replaceColors[i]);
			}
		}
		if (findTextures != null && replaceTextures != null && findTextures.length > 0) {
			md = md.cloneTextures();
			for (int i = 0; i < Math.min(findTextures.length, replaceTextures.length); i++) {
				md.retexture(findTextures[i], replaceTextures[i]);
			}
		}
		for (int i = 0; i < Math.min(recipe.bakedFind.length, recipe.bakedReplace.length); i++) {
			md.recolor(recipe.bakedFind[i], recipe.bakedReplace[i]);
		}

		// Every group list in the recipe names colours of THIS palette (source + baked recolours applied), so
		// match all of them against one snapshot rather than against colours an earlier step just rewrote.
		short[] faceColors = md.getFaceColors();
		short[] palette = faceColors.clone();

		int alpha = effectiveAlpha(layer.alpha, recipe.defaultTransparency);
		if (alpha >= 0 || recipe.hiddenGroups.length > 0) {
			md = md.cloneTransparencies(true);
			byte[] transparencies = md.getFaceTransparencies();
			if (alpha >= 0) {
				Arrays.fill(transparencies, (byte) alpha);
			}
			// Hides are written after the fill so a graded alpha never un-hides a face.
			hideGroups(palette, transparencies, recipe.hiddenGroups);
		}

		if (layer.color1 != null) {
			short hsl = toHsl(layer.color1);
			if (recipe.primaryGroups.length == 0) {
				recolorKeepLuminance(faceColors, md.getFaceTextures(), hsl);
			} else {
				recolorGroups(palette, faceColors, recipe.primaryGroups, hsl);
			}
		}
		if (layer.color2 != null && recipe.secondaryGroups.length > 0) {
			recolorGroups(palette, faceColors, recipe.secondaryGroups, toHsl(layer.color2));
		}

		int scaleX = scaleAxis(sourceScaleX, recipe.baseScaleX, layer.scalePct);
		int scaleY = scaleAxis(sourceScaleY, recipe.baseScaleY, layer.scalePct);
		int scaleZ = scaleAxis(sourceScaleZ, recipe.baseScaleZ, layer.scalePct);
		// Model space points down: the user's upward height is a negative Y, added to the recipe's own offset,
		// and so is the dip compensation a shrunken layer needs (groundLift).
		int translateX = scaledTranslate(recipe.translateX, layer.scalePct);
		int translateY = scaledTranslate(recipe.translateY, layer.scalePct) - layer.heightOffset
			- groundLift(recipe.groundDip, recipe.baseScaleY, layer.scalePct);
		int translateZ = scaledTranslate(recipe.translateZ, layer.scalePct);
		boolean needScale = scaleX != SCALE_ONE || scaleY != SCALE_ONE || scaleZ != SCALE_ONE;
		boolean needTranslate = translateX != 0 || translateY != 0 || translateZ != 0;
		if (needScale || needTranslate) {
			md = md.cloneVertices();
			if (needScale) {
				md.scale(scaleX, scaleY, scaleZ);
			}
			if (needTranslate) {
				// After the scale, as Deluxe does (its translate values are post-scale units), in one pass.
				md.translate(translateX, translateY, translateZ);
			}
		}

		Model model = md.light(
			sourceAmbient + recipe.ambientAdd + ModelData.DEFAULT_AMBIENT,
			sourceContrast + recipe.contrastAdd + ModelData.DEFAULT_CONTRAST,
			ModelData.DEFAULT_X, ModelData.DEFAULT_Y, ModelData.DEFAULT_Z);

		return new BuiltLayer(
			model,
			// Masked: out of range crashes the GPU uploader.
			layer.faceOffset & JAU_MASK,
			recipe.animationId,
			recipe.walkAnimationId,
			startPercent(recipe.startPct, layer.startPct),
			repeatCycles(recipe, layer));
	}

	/** Loads every id; merges when there are several. Null while any one of them is still streaming. */
	@Nullable private static ModelData loadAll(Client client, int[] ids) {
		ModelData[] parts = new ModelData[ids.length];
		for (int i = 0; i < ids.length; i++) {
			parts[i] = client.loadModelData(ids[i]);
			if (parts[i] == null) {
				return null;
			}
		}
		return ids.length == 1 ? parts[0] : client.mergeModels(parts, parts.length);
	}

	// ---------------------------------------------------------------- pure maths (unit-tested)

	/** Final per-axis scale in 1/128ths: source baseline × recipe base scale × the user's percent. */
	static int scaleAxis(int sourceScale, int recipeBaseScale, int scalePct) {
		return (int) ((long) sourceScale * recipeBaseScale * scalePct / (SCALE_ONE * 100L));
	}

	/**
	 * One axis of the recipe's vertex translation after the user's scale. A recipe translate recentres a mesh
	 * that sits off its origin (FIRE is a quarter tile west of it, MOKHAIOTL_GLOW 70/128 behind it), and
	 * {@code scale} works about that origin, so the misplacement grows with the model: at 200% the quarter
	 * tile is half a tile and needs twice the pull back. At 100% this is the recipe value, exactly what
	 * Deluxe applies. The layer's heightOffset is a placement, not geometry, and is never scaled.
	 */
	static int scaledTranslate(int translate, int scalePct) {
		return (int) ((long) translate * scalePct / 100);
	}

	/**
	 * How far to lift a layer so its animation stops sinking into the floor, in local units.
	 *
	 * <p>An animation's vertex translation is applied to the ANIMATED mesh, after everything this builder
	 * bakes in, so it is absolute: a walk cycle that drops the model {@code groundDip} units at its lowest
	 * frame drops it by the same {@code groundDip} whether the layer is drawn at full size or at a tenth of
	 * it. At full size the mesh is tall enough to absorb that; a 10% one is not, and it sinks. The lift is the
	 * part of the dip the layer's own height no longer covers: {@code dip * (128 - scale) / 128}, where
	 * {@code scale} is the layer's Y scale in 1/128ths RELATIVE TO the source's natural size — the recipe's
	 * base scale with the user's percent on it, which is exactly what {@link #scaleAxis} multiplies the
	 * source's own {@code heightScale} / {@code resizeY} by. Full size lifts nothing, and a layer scaled ABOVE
	 * full size is never pushed down (its own extra height already covers the dip).
	 *
	 * <p>Integer division throughout, so the lift rounds toward zero and can never overshoot the dip.
	 */
	static int groundLift(int groundDip, int recipeBaseScaleY, int scalePct) {
		if (groundDip == 0) {
			return 0;
		}
		long effectiveScale = (long) recipeBaseScaleY * scalePct / 100;
		if (effectiveScale >= SCALE_ONE) {
			return 0;
		}
		return (int) ((long) groundDip * (SCALE_ONE - effectiveScale) / SCALE_ONE);
	}

	/**
	 * The idle animation's start, as a percent of the loop (0..99), from the recipe's tuned default and the
	 * layer's offset. The rule: they ADD and wrap. A layer at 0 — the default, and all a stock beam ever has —
	 * starts where the recipe says (past the dip a curated {@code startPct} was set to skip); a non-zero layer
	 * value moves on from there, so the builder's slider is continuous from the recipe's phase instead of
	 * jumping to the raw phase at 1, and 100 minus the recipe value still reaches the raw start. The same
	 * arithmetic as Deluxe's {@code seek} (startPercent + offset); the half-cycle overlay adds 50 more.
	 */
	static int startPercent(int recipeStartPct, int layerStartPct) {
		return Math.floorMod(recipeStartPct + layerStartPct, 100);
	}

	/**
	 * Client ticks from one play of this layer to the next, for {@code LayerController.animate}: the layer's
	 * {@code repeatSeconds} in cycles for a ONE-SHOT recipe, and 0 — never — for a looping one.
	 *
	 * <p>The recipe decides, not the layer: a looping idle and a walk cycle have no end to repeat from, so a
	 * {@code repeatSeconds} that rode along on such a layer (a user who set a gap and then swapped the effect,
	 * a hand-edited file) must not reach the renderer as a schedule it would never keep. The seconds are snapped
	 * as {@code BeamLayer.normalize} would snap them, so an unnormalized layer from disk cannot ask for a gap
	 * the row does not offer either.
	 */
	static int repeatCycles(EffectRecipe recipe, BeamLayer layer) {
		if (!recipe.isOneShot()) {
			return 0;
		}
		return BeamLayer.nearestRepeatSeconds(layer.repeatSeconds) * CYCLES_PER_SECOND;
	}

	/** The layer's alpha wins over the recipe default; either is -1 for "leave the model's own". Clamped to 0..252. */
	static int effectiveAlpha(int layerAlpha, int recipeDefault) {
		int a = layerAlpha >= 0 ? layerAlpha : recipeDefault;
		return a < 0 ? -1 : Math.min(MAX_GRADED_ALPHA, a);
	}

	/** Parses RRGGBB / #RRGGBB into 0xRRGGBB. */
	static int parseRgb(String hex) {
		if (hex == null) {
			throw new IllegalArgumentException("colour is null");
		}
		String h = hex.trim();
		if (h.startsWith("#")) {
			h = h.substring(1);
		}
		if (h.length() != 6) {
			throw new IllegalArgumentException("colour must be RRGGBB hex, got '" + hex + "'");
		}
		try {
			return Integer.parseInt(h, 16);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("colour must be RRGGBB hex, got '" + hex + "'", e);
		}
	}

	/** RRGGBB → packed Jagex HSL via the API's quantiser at brightness 1.0 (the value the client uses). */
	static short toHsl(String hex) {
		return JagexColor.rgbToHSL(parseRgb(hex), 1.0d);
	}

	/**
	 * Recolour every untextured face to the hue and saturation of {@code hsl} while keeping each face's own
	 * luminance, so the model's shading survives. Textured faces never read their colour short and are skipped.
	 *
	 * @return the number of faces changed
	 */
	static int recolorKeepLuminance(short[] faceColors, @Nullable short[] faceTextures, short hsl) {
		int hue = JagexColor.unpackHue(hsl);
		int sat = JagexColor.unpackSaturation(hsl);
		int changed = 0;
		for (int i = 0; i < faceColors.length; i++) {
			if (faceTextures != null && faceTextures[i] != -1) {
				continue;
			}
			faceColors[i] = JagexColor.packHSL(hue, sat, JagexColor.unpackLuminance(faceColors[i]));
			changed++;
		}
		return changed;
	}

	/**
	 * Set every face whose palette colour is in {@code groups} to {@code hsl}. Matching is against the
	 * snapshot, so a colour an earlier group rewrote can still be found by a later one and a replacement
	 * colour is never re-matched.
	 *
	 * @return the number of faces changed
	 */
	static int recolorGroups(short[] palette, short[] faceColors, short[] groups, short hsl) {
		int changed = 0;
		for (int i = 0; i < faceColors.length; i++) {
			if (contains(groups, palette[i])) {
				faceColors[i] = hsl;
				changed++;
			}
		}
		return changed;
	}

	/**
	 * Hide every face whose palette colour is in {@code groups} by writing the 254 marker into its
	 * transparency byte (must happen before {@code light()}).
	 *
	 * @return the number of faces hidden
	 */
	static int hideGroups(short[] palette, byte[] transparencies, short[] groups) {
		if (groups.length == 0) {
			return 0;
		}
		int hidden = 0;
		for (int i = 0; i < transparencies.length && i < palette.length; i++) {
			if (contains(groups, palette[i])) {
				transparencies[i] = HIDE_FACE;
				hidden++;
			}
		}
		return hidden;
	}

	private static boolean contains(short[] groups, short value) {
		for (short g : groups) {
			if (g == value) {
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- cache decoders (unit-tested)

	/** resizeX/Y/Z of an item definition (config archive 10); 128 = unchanged. */
	static final class ItemResize {
		int x = SCALE_ONE;
		int y = SCALE_ONE;
		int z = SCALE_ONE;
		/** Non-null when the walk stopped early (unknown opcode, truncated data); the defaults then apply. */
		String warning;
	}

	/**
	 * Walks an item definition (config archive 10) with the exact payload lengths of the cache module's
	 * ItemLoader (1.12.37) and returns resizeX/resizeY/resizeZ (default 128). Any opcode the loader does not
	 * know stops the walk with a warning, as does a record cut inside a payload; the defaults then apply.
	 *
	 * <p>Two records are easy to mis-step and are pinned by tests: the sub-op / conditional-op opcodes 200..202
	 * (ItemLoader:366-377 hand them to EntityOpsLoader — fixed fields then a string; skipping them as
	 * payload-less reads the op text, e.g. the 'n' and 'p' of "Open", as resize opcodes) and the params opcode
	 * 249 (InputStream.readParams: type 1 = string, type 2 = 8-byte long, anything else = 4-byte int).
	 */
	static ItemResize decodeItemResize(@Nullable byte[] data) {
		ItemResize out = new ItemResize();
		if (data == null) {
			out.warning = "no config bytes";
			return out;
		}
		int[] pos = {0};
		try {
			while (pos[0] < data.length) {
				int op = u8(data, pos);
				if (op == 0) {
					break;
				}
				if (op == 1 || op == 4 || op == 5 || op == 6 || op == 7 || op == 8 || op == 24 || op == 26
					|| op == 78 || op == 79 || (op >= 90 && op <= 95) || op == 97 || op == 98
					|| op == 139 || op == 140 || op == 148 || op == 149) {
					pos[0] += 2;
				} else if (op == 2 || op == 3 || op == 9 || (op >= 30 && op < 40)) {
					cstr(data, pos);
				} else if (op == 11 || op == 15 || op == 16 || op == 65 || op == 160) {
					// no payload
				} else if (op == 200) {
					// EntityOpsLoader.decodeSubOp: index u8, subID u8, text
					pos[0] += 2;
					cstr(data, pos);
				} else if (op == 201) {
					// EntityOpsLoader.decodeConditionalOp: index u8, varp u16, varb u16, min i32, max i32, text
					pos[0] += 13;
					cstr(data, pos);
				} else if (op == 202) {
					// EntityOpsLoader.decodeConditionalSubOp: index u8, subID u16, varp u16, varb u16, min i32,
					// max i32, text
					pos[0] += 15;
					cstr(data, pos);
				} else if (op == 12 || op == 44 || op == 46 || op == 47 || op == 49 || op == 50
					|| op == 51 || op == 52 || op == 53 || op == 54) {
					pos[0] += 4;
				} else if (op == 13 || op == 14 || op == 27 || op == 42 || op == 113 || op == 114 || op == 115) {
					pos[0] += 1;
				} else if (op == 23 || op == 25) {
					pos[0] += 3;
				} else if (op == 45 || op == 48) {
					pos[0] += 5;
				} else if (op == 40 || op == 41) {
					int n = u8(data, pos);
					pos[0] += n * 4;
				} else if (op == 43) {
					u8(data, pos); // op id
					while (true) {
						int subop = u8(data, pos);
						if (subop == 0) {
							break;
						}
						cstr(data, pos);
					}
				} else if (op == 75) {
					pos[0] += 2;
				} else if (op >= 100 && op < 110) {
					pos[0] += 4;
				} else if (op == 110) {
					out.x = u16(data, pos);
				} else if (op == 111) {
					out.y = u16(data, pos);
				} else if (op == 112) {
					out.z = u16(data, pos);
				} else if (op == 249) {
					// InputStream.readParams: per entry a type byte, a 24-bit key, then a string (type 1), a
					// long (type 2) or an int (anything else).
					int n = u8(data, pos);
					for (int i = 0; i < n; i++) {
						int type = u8(data, pos);
						pos[0] += 3; // key (24-bit)
						if (type == 1) {
							cstr(data, pos);
						} else if (type == 2) {
							pos[0] += 8;
						} else {
							pos[0] += 4;
						}
					}
				} else {
					out.warning = "unknown item opcode " + op + " at " + pos[0] + "; resize may be default";
					return out;
				}
			}
		} catch (RuntimeException e) {
			out.warning = "item config walk failed: " + e;
		}
		if (out.warning == null && pos[0] > data.length) {
			// Only a fixed-length skip can run past the end (u8/u16 throw, cstr stops): the record is cut short.
			out.warning = "item config truncated inside a payload at " + pos[0] + "; resize may be default";
		}
		return out;
	}

	private static int u8(byte[] d, int[] pos) {
		return d[pos[0]++] & 0xff;
	}

	private static int u16(byte[] d, int[] pos) {
		int hi = u8(d, pos);
		int lo = u8(d, pos);
		return (hi << 8) | lo;
	}

	private static String cstr(byte[] d, int[] pos) {
		StringBuilder sb = new StringBuilder();
		while (pos[0] < d.length) {
			int c = u8(d, pos);
			if (c == 0) {
				break;
			}
			sb.append((char) c);
		}
		return sb.toString();
	}
}
