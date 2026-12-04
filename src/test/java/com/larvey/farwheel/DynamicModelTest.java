package com.larvey.farwheel;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiDirection;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class DynamicModelTest {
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
