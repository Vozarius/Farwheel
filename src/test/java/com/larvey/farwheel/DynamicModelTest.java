package com.larvey.farwheel;

import com.mojang.blaze3d.platform.NativeImage;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiDirection;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceMetadata;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class DynamicModelTest {
	@Test
	void projectedFaceRetainsItsAlphaAndOnlyMissingFacesUseTheFallback() {
		var id = ResourceLocation.parse("test:glass");
		var image = new NativeImage(1, 1, true);
		try (var contents = new SpriteContents(id, new FrameSize(1, 1), image, ResourceMetadata.EMPTY)) {
			var sprite = new TextureAtlasSprite(id, contents, 1, 1, 0, 0) {};
			var face = new Quad(
				new Vector3f[]{new Vector3f(0, 0, 1), new Vector3f(1, 0, 1), new Vector3f(1, 1, 1), new Vector3f(0, 1, 1)},
				new Vector2f[]{new Vector2f(), new Vector2f(1, 0), new Vector2f(1, 1), new Vector2f(0, 1)},
				sprite, -1, null, List.of(), Quad.Alpha.TRANSLUCENT, null);
			int fallback = 0xff314159;
			int[] expected = new int[256];
			assertArrayEquals(expected, DhQuads.facePixels(List.of(face), EDhApiDirection.SOUTH, fallback));
			Arrays.fill(expected, fallback);
			assertArrayEquals(expected, DhQuads.facePixels(List.of(face), EDhApiDirection.NORTH, fallback));

			image.setPixelRGBA(0, 0, 0x80404040);
			Arrays.fill(expected, 0x80404040);
			assertArrayEquals(expected, DhQuads.facePixels(List.of(face), EDhApiDirection.SOUTH, fallback));
		}
	}

	@Test
	void aFullCacheMakesRoomForNewAppearancesAndCanBakeEvictedOnesAgain() {
		var cache = DynamicModel.newRenderedCache(8 * 1024);
		var stone = appearance(0xFF868686);
		var concrete = appearance(0xFF101010);
		var glass = appearance(0x80AFD9D9);

		cache.put("stone", stone);
		cache.put("concrete", concrete);
		assertSame(concrete, cache.getIfPresent("concrete"));
		assertNull(cache.getIfPresent("stone"));

		cache.put("glass", glass);
		assertSame(glass, cache.getIfPresent("glass"));
		assertNull(cache.getIfPresent("concrete"));

		cache.put("stone", stone);
		assertSame(stone, cache.getIfPresent("stone"));
		assertNull(cache.getIfPresent("glass"));
	}

	private static DynamicModel.Rendered appearance(int color) {
		return new DynamicModel.Rendered(List.of(), new int[EDhApiDirection.values().length][16 * 16], color);
	}
}
