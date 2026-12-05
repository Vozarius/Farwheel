package com.larvey.farwheel;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiBlockMaterial;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiDirection;
import com.seibel.distanthorizons.api.interfaces.block.IDhApiBlockStateWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockStateWrapperCreatedEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockTextureOverrideEvent;
import com.seibel.distanthorizons.api.objects.render.DhApiModelQuad;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bridges a saved appearance to the existing DH model and texture events. */
public final class DynamicModel {
	public interface State {
		IBlockStateWrapper farwheel$base();
		String farwheel$payload();
		void farwheel$setModel(IBlockStateWrapper base, String serial, String payload);
	}

	record Rendered(List<DhApiModelQuad> quads, int[][] faces, int color) {}
	private record VariantKey(IBlockStateWrapper base, String payload) {}

	// Palette entries may outlive this cache in DH, so eviction never changes their identity.
	private static final Cache<VariantKey, IBlockStateWrapper> WRAPPERS = CacheBuilder.newBuilder()
		.maximumWeight(8 * 1024 * 1024)
		.weigher((VariantKey key, IBlockStateWrapper value) -> 192 + key.base().getSerialString().length() * 2 + key.payload().length() * 4)
		.build();
	private static final Map<ResourceLocation, WeakReference<TextureAtlas>> ATLASES = new HashMap<>();
	private static final Cache<String, Rendered> RENDERED = newRenderedCache(16 * 1024 * 1024);
	// Untextured LODs and DH registry lookups can reuse the color without keeping all the quad textures alive.
	private static final Cache<String, OptionalInt> COLORS = CacheBuilder.newBuilder()
		.maximumWeight(4 * 1024 * 1024)
		.weigher((String payload, OptionalInt color) -> 128 + payload.length() * 2)
		.build();
	private static final Rendered UNAVAILABLE = new Rendered(List.of(), new int[0][], 0);
	private static final AtomicBoolean REPORTED_INVALID_MODEL = new AtomicBoolean();

	// The multi-loader DH JAR relocates its NeoForge wrapper. Resolve the constructor once on the actual wrapper class.
	private static final ClassValue<Constructor<?>> CONSTRUCTOR = new ClassValue<>() {
		@Override
		protected Constructor<?> computeValue(Class<?> type) {
			try {
				Constructor<?> constructor = type.getDeclaredConstructor(BlockState.class, ILevelWrapper.class,
					DhApiBlockStateWrapperCreatedEvent.EventParam.class);
				constructor.setAccessible(true);
				return constructor;
			} catch (ReflectiveOperationException error) {
				throw new IllegalStateException("Cannot construct a Distant Horizons block-state wrapper", error);
			}
		}
	};

	private DynamicModel() {}

	static Cache<String, Rendered> newRenderedCache(int maxBytes) {
		return CacheBuilder.newBuilder()
			.maximumWeight(maxBytes)
			// Bakes and invalidation are already serialized by the atlas lock.
			.concurrencyLevel(1)
			// Each API quad has one 16 x 16 pixel tile and five coordinate arrays.
			.weigher((String payload, Rendered model) -> 128 + payload.length() * 2
				+ model.quads().size() * 1280 + model.faces().length * 1040)
			.build();
	}

	public static boolean isVariant(IDhApiBlockStateWrapper wrapper) {
		return wrapper instanceof State state && state.farwheel$base() != null;
	}

	public static IBlockStateWrapper base(IBlockStateWrapper wrapper) {
		return isVariant(wrapper) ? ((State) wrapper).farwheel$base() : wrapper;
	}

	public static IBlockStateWrapper variant(IBlockStateWrapper base, ILevelWrapper level, String payload) {
		if (!(base instanceof State) || !(base.getWrappedMcObject() instanceof BlockState blockState)
			|| payload.isEmpty() || payload.length() > SavedModel.MAX_PAYLOAD_LENGTH) {
			return base;
		}
		return WRAPPERS.asMap().computeIfAbsent(new VariantKey(base, payload), key -> {
			try {
				var rules = new DhApiBlockStateWrapperCreatedEvent.EventParam(base);
				rules.setAllowApiModelOverride(true);
				rules.setAllowApiTextureOverride(true);
				rules.setOpacity(base.getOpacity());
				rules.setBlockMaterial(EDhApiBlockMaterial.getFromIndex(base.getMaterialId()));
				IBlockStateWrapper wrapper = (IBlockStateWrapper) CONSTRUCTOR.get(base.getClass()).newInstance(blockState, level, rules);
				((State) wrapper).farwheel$setModel(base, base.getSerialString() + SavedModel.MARKER + payload, payload);
				return wrapper;
			} catch (ReflectiveOperationException | RuntimeException error) {
				reportInvalid("Could not create a dynamic LOD state for " + blockState, error);
				return base;
			}
		});
	}

	public static String paletteMarker() {
		return SavedModel.MARKER;
	}

	public static void atlasStitched(TextureAtlas atlas) {
		synchronized (DhQuads.ATLAS_LOCK) {
			ATLASES.put(atlas.location(), new WeakReference<>(atlas));
		}
	}

	public static void clearRenderCache() {
		synchronized (DhQuads.ATLAS_LOCK) {
			RENDERED.invalidateAll();
			COLORS.invalidateAll();
		}
	}

	public static IBlockStateWrapper renderState(IBlockStateWrapper wrapper) {
		if (isVariant(wrapper)) {
			OptionalInt color = COLORS.getIfPresent(((State) wrapper).farwheel$payload());
			if (!Config.ENABLED.get() || color != null && color.isEmpty()) {
				return base(wrapper);
			}
		}
		return wrapper;
	}

	public static Integer color(IBlockStateWrapper wrapper) {
		if (!isVariant(wrapper) || !Config.ENABLED.get()) {
			return null;
		}
		String payload = ((State) wrapper).farwheel$payload();
		OptionalInt color = COLORS.getIfPresent(payload);
		if (color != null) {
			return color.isPresent() ? color.getAsInt() : null;
		}
		Rendered model = rendered(wrapper, payload);
		return model == null ? null : model.color();
	}

	static void overrideTexture(DhApiBlockTextureOverrideEvent.EventParam event) {
		Rendered model = rendered(event.getBlockStateWrapper());
		if (model == null) {
			return;
		}
		int[] pixels = model.faces()[event.getFaceDirection().ordinal()];
		for (int v = 0; v < 16; v++) {
			for (int u = 0; u < 16; u++) {
				int color = pixels[v * 16 + u];
				event.setColor(u, v, FastColor.ARGB32.alpha(color), FastColor.ARGB32.red(color), FastColor.ARGB32.green(color), FastColor.ARGB32.blue(color));
			}
		}
	}

	static Rendered rendered(IDhApiBlockStateWrapper wrapper) {
		if (!isVariant(wrapper) || !Config.ENABLED.get()) {
			return null;
		}
		return rendered(wrapper, ((State) wrapper).farwheel$payload());
	}

	private static Rendered rendered(IDhApiBlockStateWrapper wrapper, String payload) {
		Rendered model = RENDERED.getIfPresent(payload);
		if (model == null) {
			synchronized (DhQuads.ATLAS_LOCK) {
				model = RENDERED.getIfPresent(payload);
				if (model == null) {
					try {
						model = bake(payload);
					} catch (IOException | RuntimeException error) {
						reportInvalid("Could not bake a saved dynamic LOD model for " + wrapper.getWrappedMcObject(), error);
						model = UNAVAILABLE;
					}
					RENDERED.put(payload, model);
					COLORS.put(payload, model == UNAVAILABLE ? OptionalInt.empty() : OptionalInt.of(model.color()));
				}
			}
		}
		return model == UNAVAILABLE ? null : model;
	}

	private static Rendered bake(String payload) throws IOException {
		List<Quad> quads = new ArrayList<>();
		for (SavedModel.Surface surface : SavedModel.decode(payload)) {
			WeakReference<TextureAtlas> reference = ATLASES.get(surface.atlas());
			TextureAtlas atlas = reference == null ? null : reference.get();
			if (atlas == null) {
				throw new IOException("Texture atlas unavailable: " + surface.atlas());
			}
			quads.add(surface.withSprite(atlas.getSprite(surface.sprite())));
		}
		QuadMerger.Level merging = Config.MODEL_MERGING.get();
		List<Quad> merged = QuadMerger.merge(quads, merging == QuadMerger.Level.AGGRESSIVE ? QuadMerger.Level.SAFE : merging);
		List<DhApiModelQuad> model = merged.stream().map(DhQuads::modelQuad).toList();
		boolean translucent = quads.stream().allMatch(quad -> quad.alpha() == Quad.Alpha.TRANSLUCENT);
		int average = averageColor(model.stream().map(quad -> quad.argbPixels).toList(), translucent);
		int[][] faces = new int[EDhApiDirection.values().length][];
		for (EDhApiDirection direction : EDhApiDirection.values()) {
			int[] pixels = DhQuads.facePixels(quads, direction);
			if (averageColor(List.of(pixels), translucent) == 0) {
				java.util.Arrays.fill(pixels, average);
			}
			faces[direction.ordinal()] = pixels;
		}
		int top = averageColor(List.of(faces[EDhApiDirection.UP.ordinal()]), translucent);
		return new Rendered(model, faces, top);
	}

	public static int averageColor(List<int[]> tiles, boolean translucent) {
		long alpha = 0;
		long red = 0;
		long green = 0;
		long blue = 0;
		int visible = 0;
		for (int[] tile : tiles) {
			for (int color : tile) {
				int opacity = FastColor.ARGB32.alpha(color);
				if (opacity != 0) {
					alpha += opacity;
					red += (long) FastColor.ARGB32.red(color) * opacity;
					green += (long) FastColor.ARGB32.green(color) * opacity;
					blue += (long) FastColor.ARGB32.blue(color) * opacity;
					visible++;
				}
			}
		}
		return visible == 0 ? 0 : FastColor.ARGB32.color(translucent ? (int) (alpha / visible) : 255,
			(int) (red / alpha), (int) (green / alpha), (int) (blue / alpha));
	}

	static void reportInvalid(String message, Exception error) {
		if (REPORTED_INVALID_MODEL.compareAndSet(false, true)) {
			Farwheel.LOGGER.warn(message + " (further dynamic model errors are suppressed)", error);
		} else {
			Farwheel.LOGGER.debug(message, error);
		}
	}
}
