package com.lootandbeam.effects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import com.lootandbeam.effects.LayerBuilder.ItemResize;
import org.junit.Test;

/**
 * Pins the cache-archive item resize decoder with hand-built
 * byte records. A mis-stepped opcode silently shifts every later field, so each payload length is exercised.
 */
public class LayerBuilderDecodeTest
{
	// ---------------------------------------------------------------- item resize (archive 10)

	@Test
	public void nullBytesGiveDefaultsWithAWarning()
	{
		final ItemResize r = LayerBuilder.decodeItemResize(null);
		assertEquals(128, r.x);
		assertEquals(128, r.y);
		assertEquals(128, r.z);
		assertNotNull(r.warning);
	}

	@Test
	public void resizeOpcodesAreRead()
	{
		final ItemResize r = LayerBuilder.decodeItemResize(bytes(
			110, 0x00, 0x40,
			111, 0x00, 0x60,
			112, 0x01, 0x00,
			0));
		assertEquals(64, r.x);
		assertEquals(96, r.y);
		assertEquals(256, r.z);
		assertNull(r.warning);
	}

	@Test
	public void everyPayloadClassIsSkippedByItsExactLength()
	{
		// One opcode from each length bucket of ItemLoader, then the resize we want to reach.
		final ItemResize r = LayerBuilder.decodeItemResize(bytes(
			1, 0x11, 0x22,                              // u16
			2, 'S', 'w', 'o', 'r', 'd', 0,              // string
			11,                                         // no payload
			12, 1, 2, 3, 4,                             // int
			13, 5,                                      // byte
			23, 1, 2, 3,                                // u16 + byte
			45, 1, 2, 3, 4, 5,                          // 5 bytes
			40, 2, 1, 2, 3, 4, 5, 6, 7, 8,              // n pairs of u16
			41, 1, 1, 2, 3, 4,                          // n pairs of u16
			43, 9, 1, 'a', 0, 2, 'b', 0, 0,             // op id, then (subop, string)* until 0
			75, 1, 2,                                   // u16
			100, 1, 2, 3, 4,                            // stack (u16 + u16)
			249, 2, 1, 0, 0, 1, 'v', 0, 0, 0, 0, 2, 1, 2, 3, 4,  // params: string then int
			110, 0x00, 0x50,
			0));
		assertNull(r.warning);
		assertEquals(80, r.x);
	}

	@Test
	public void unknownOpcodeStopsWithAWarningAndDefaults()
	{
		final ItemResize r = LayerBuilder.decodeItemResize(bytes(110, 0x00, 0x40, 250, 1, 2, 111, 0x00, 0x60, 0));
		assertEquals("fields before the unknown opcode survive", 64, r.x);
		assertEquals("nothing after it is decoded", 128, r.y);
		assertNotNull(r.warning);
		assertTrue(r.warning.contains("250"));
	}

	@Test
	public void truncatedRecordWarnsInsteadOfThrowing()
	{
		final ItemResize r = LayerBuilder.decodeItemResize(bytes(110, 0x00));
		assertEquals(128, r.x);
		assertNotNull(r.warning);
		assertFalse(r.warning.isEmpty());
	}

	@Test
	public void recordCutInsideAFixedPayloadWarns()
	{
		// Opcode 201 promises thirteen fixed bytes and a string; only two of them are here.
		final ItemResize r = LayerBuilder.decodeItemResize(bytes(110, 0x00, 0x40, 201, 2, 0x03));
		assertEquals("fields before the cut survive", 64, r.x);
		assertNotNull(r.warning);
		assertTrue(r.warning.contains("truncated"));
	}

	@Test
	public void opcode200SubOpCarriesIndexSubIdAndText()
	{
		// ItemLoader 1.12.37:366-368 -> EntityOpsLoader.decodeSubOp: index u8, subID u8, then a string. "Open"
		// holds 'p' (112) and 'n' (110): read as opcodes they overwrite a resize axis with text bytes.
		final ItemResize r = LayerBuilder.decodeItemResize(bytes(
			200, 4, 1, 'O', 'p', 'e', 'n', 0,
			110, 0x00, 0x50,
			0));
		assertNull(r.warning);
		assertEquals(80, r.x);
		assertEquals(128, r.y);
		assertEquals("no text byte reached the resize fields", 128, r.z);
	}

	@Test
	public void opcode201ConditionalOpCarriesVarpVarbRangeAndText()
	{
		// ItemLoader:369-371 -> decodeConditionalOp: index u8, varp u16, varb u16, min i32, max i32, then a string.
		final ItemResize r = LayerBuilder.decodeItemResize(bytes(
			201, 2, 0x03, 0xE8, 0xFF, 0xFF, 0, 0, 0, 1, 0x7F, 0xFF, 0xFF, 0xFF, 'O', 'p', 'e', 'n', 0,
			110, 0x00, 0x50,
			0));
		assertNull(r.warning);
		assertEquals(80, r.x);
		assertEquals(128, r.y);
		assertEquals(128, r.z);
	}

	@Test
	public void opcode202ConditionalSubOpCarriesASixteenBitSubId()
	{
		// ItemLoader:372-374 -> decodeConditionalSubOp: index u8, subID u16, varp u16, varb u16, min i32,
		// max i32, then a string: fifteen fixed bytes, two more than opcode 201.
		final ItemResize r = LayerBuilder.decodeItemResize(bytes(
			202, 1, 0x00, 0x05, 0x03, 0xE8, 0xFF, 0xFF, 0, 0, 0, 0, 0, 0, 0, 9, 'O', 'p', 'e', 'n', 0,
			110, 0x00, 0x50,
			0));
		assertNull(r.warning);
		assertEquals(80, r.x);
		assertEquals(128, r.y);
		assertEquals(128, r.z);
	}

	@Test
	public void paramsDistinguishStringLongAndIntValues()
	{
		// InputStream.readParams (1.12.37:268-295): type 1 = string, type 2 = long (8 bytes), anything else = int.
		// Skipping only four bytes of the long leaves its low bytes to be read as opcodes, here ending the
		// walk before the resize record.
		final ItemResize r = LayerBuilder.decodeItemResize(bytes(
			249, 3,
			1, 0, 0, 1, 'v', 0,                            // string
			2, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0x0B, 0xB8,      // long 3000
			0, 0, 0, 3, 0, 0, 0x27, 0x10,                  // int 10000
			110, 0x00, 0x50,
			0));
		assertNull(r.warning);
		assertEquals(80, r.x);
	}

	private static byte[] bytes(int... values)
	{
		final byte[] out = new byte[values.length];
		for (int i = 0; i < values.length; i++)
		{
			out[i] = (byte) values[i];
		}
		return out;
	}
}
