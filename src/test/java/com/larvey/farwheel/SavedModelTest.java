package com.larvey.farwheel;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiDirection;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.zip.DeflaterOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class SavedModelTest {
	private static SavedModel.Surface surface(String sprite, int color, EDhApiDirection side, Quad.Alpha alpha, int[] corners) {
		return new SavedModel.Surface(
			ResourceLocation.parse("minecraft:textures/atlas/blocks.png"), ResourceLocation.parse(sprite),
			new Vector3f[]{new Vector3f(), new Vector3f(0, 0.5f, 0), new Vector3f(1, 0.5f, 0), new Vector3f(1, 0, 0)},
			new Vector2f[]{new Vector2f(0.25f, 1), new Vector2f(0.25f, 0), new Vector2f(0.75f, 0), new Vector2f(0.75f, 1)},
			color, side, alpha, corners
		);
	}

	@Test
	void retainsSeparateMaterialsAndTheirGeometry() throws IOException {
		var glass = surface("example:block/glass", 0xFFA0DAE0, EDhApiDirection.NORTH, Quad.Alpha.TRANSLUCENT, null);
		var leaf = surface("other:block/leaves", -1, null, Quad.Alpha.CUTOUT, new int[]{-1, 0xFF247E39, -1, 0xFF247E39});
		String payload = SavedModel.encode(List.of(glass, leaf));
		List<SavedModel.Surface> restored = SavedModel.decode(payload);

		assertEquals(payload, SavedModel.encode(restored));
		assertArrayEquals(glass.corners(), restored.getFirst().corners());
		assertArrayEquals(glass.uvs(), restored.getFirst().uvs());
		assertEquals(glass.cull(), restored.getFirst().cull());
		assertEquals(glass.alpha(), restored.getFirst().alpha());
		assertEquals(glass.sprite(), restored.getFirst().sprite());
		assertEquals(leaf.sprite(), restored.getLast().sprite());
		assertEquals(leaf.alpha(), restored.getLast().alpha());
		assertNull(restored.getLast().cull());
		assertArrayEquals(leaf.cornerColors(), restored.getLast().cornerColors());
	}

	@Test
	void identicalAppearancesShareKeysAndMaterialChangesProduceDifferentKeys() throws IOException {
		var original = surface("example:block/planks", -1, EDhApiDirection.NORTH, Quad.Alpha.OPAQUE, null);
		var same = surface("example:block/planks", -1, EDhApiDirection.NORTH, Quad.Alpha.OPAQUE, null);
		var colorChanged = surface("example:block/planks", 0xFFAA1122, EDhApiDirection.NORTH, Quad.Alpha.OPAQUE, null);
		var spriteChanged = surface("example:block/slate", -1, EDhApiDirection.NORTH, Quad.Alpha.OPAQUE, null);
		var layerChanged = surface("example:block/planks", -1, EDhApiDirection.NORTH, Quad.Alpha.TRANSLUCENT, null);
		var uvChanged = surface("example:block/planks", -1, EDhApiDirection.NORTH, Quad.Alpha.OPAQUE, null);
		uvChanged.uvs()[0].x = 0.125f;
		assertEquals(original, same);
		assertEquals(original.hashCode(), same.hashCode());
		assertNotEquals(original, colorChanged);
		assertNotEquals(original, spriteChanged);
		assertNotEquals(original, layerChanged);
		assertNotEquals(original, uvChanged);
		String key = SavedModel.encode(List.of(original));
		assertEquals(key, SavedModel.encode(List.of(same)));
		assertNotEquals(key, SavedModel.encode(List.of(colorChanged)));
		assertNotEquals(key, SavedModel.encode(List.of(spriteChanged)));
		assertNotEquals(key, SavedModel.encode(List.of(layerChanged)));
		assertNotEquals(key, SavedModel.encode(List.of(original, same)));
		assertFalse(key.contains(SavedModel.MARKER));
	}

	@Test
	void rejectsMalformedAndOversizedPaletteEntries() throws IOException {
		var quad = surface("example:block/glass", -1, EDhApiDirection.NORTH, Quad.Alpha.TRANSLUCENT, null);
		assertThrows(IOException.class, () -> SavedModel.encode(Collections.nCopies(513, quad)));
		assertThrows(IOException.class, () -> SavedModel.decode("!bad"));
		assertThrows(IOException.class, () -> SavedModel.decode("A".repeat(SavedModel.MAX_PAYLOAD_LENGTH + 1)));
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(bytes))) {
			out.writeShort(65_535);
		}
		assertThrows(IOException.class, () -> SavedModel.decode(Base64.getUrlEncoder().encodeToString(bytes.toByteArray())));
	}

	@Test
	void coarseColorUsesVisibleTexelsAndTranslucentAlpha() {
		assertEquals(0x80123456, DynamicModel.averageColor(List.of(new int[]{0, 0x80123456, 0}), true));
		assertEquals(0xFF123456, DynamicModel.averageColor(List.of(new int[]{0, 0x80123456, 0}), false));
		assertEquals(0, DynamicModel.averageColor(List.of(new int[]{0}), false));
	}
}
