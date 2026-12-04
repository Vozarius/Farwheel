package com.larvey.farwheel;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.Interners;
import com.google.common.collect.Interner;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.extensions.IBakedModelExtension;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Captures client model data on its owning thread before DH converts a chunk to its palette. */
public final class DynamicModels {
	private static final int CAPTURE_BATCH = 4;
	private static final int UPDATE_BATCH = 24;
	private static final int MAX_CHUNK_SNAPSHOT_WEIGHT = 2 * 1024 * 1024;
	private static final Interner<String> PAYLOADS = Interners.newWeakInterner();
	private static final Map<BlockState, Boolean> CANDIDATES = new IdentityHashMap<>();
	private static final ClassValue<Boolean> GATHERS_MODEL_DATA = new ClassValue<>() {
		@Override
		protected Boolean computeValue(Class<?> modelClass) {
			try {
				return modelClass.getMethod("getModelData", BlockAndTintGetter.class, BlockPos.class, BlockState.class, ModelData.class)
					.getDeclaringClass() != IBakedModelExtension.class;
			} catch (NoSuchMethodException error) {
				throw new IllegalStateException("BakedModel is missing the NeoForge model data API", error);
			}
		}
	};
	private static volatile Session active;

	private record Appearance(BlockState state, String payload) {}

	public static final class Snapshot {
		private final Long2ObjectMap<Appearance> models;
		private final int weight;
		private volatile boolean applied;
		// Updated only by the client tick. DH may debounce or defer the queued update.
		private int retryAt;
		private int retryDelay = 20;

		private Snapshot(Long2ObjectMap<Appearance> models, int weight) {
			this.models = Long2ObjectMaps.unmodifiable(models);
			this.weight = weight;
		}

		public IBlockStateWrapper modelAt(IBlockStateWrapper block, ILevelWrapper level, long pos) {
			Appearance appearance = models.get(pos);
			return appearance != null && appearance.state() == block.getWrappedMcObject()
				? DynamicModel.variant(block, level, appearance.payload()) : block;
		}

		public void applied() {
			applied = true;
		}
	}

	private static final class Session {
		final WeakReference<ClientLevel> client;
		volatile WeakReference<ServerLevel> server = new WeakReference<>(null);
		final Set<Long> loaded = new HashSet<>();
		final Set<Long> captures = new LinkedHashSet<>();
		final Set<Long> updates = new LinkedHashSet<>();
		final Cache<Long, Snapshot> snapshots = CacheBuilder.newBuilder()
			.maximumWeight(16 * 1024 * 1024)
			.weigher((Long pos, Snapshot snapshot) -> snapshot.weight)
			.build();
		int ticks;
		boolean reportedOversize;

		Session(ClientLevel level) {
			client = new WeakReference<>(level);
		}
	}

	private DynamicModels() {}

	static void onChunkLoad(ChunkEvent.Load event) {
		if (event.getLevel() instanceof ClientLevel level && Minecraft.getInstance().isSameThread()) {
			Session session = session(level);
			long key = event.getChunk().getPos().toLong();
			session.loaded.add(key);
			if (!Config.ENABLED.get()) {
				return;
			}
			session.captures.add(key);
			// A newly available neighbor can change previously captured connected textures.
			ChunkPos pos = event.getChunk().getPos();
			for (int z = pos.z - 1; z <= pos.z + 1; z++) {
				for (int x = pos.x - 1; x <= pos.x + 1; x++) {
					long neighbor = ChunkPos.asLong(x, z);
					if (session.loaded.contains(neighbor) && session.snapshots.getIfPresent(neighbor) != null) {
						session.captures.add(neighbor);
					}
				}
			}
		}
	}

	static void onChunkUnload(ChunkEvent.Unload event) {
		Session session = active;
		if (session != null && event.getLevel() == session.client.get() && Minecraft.getInstance().isSameThread()) {
			long key = event.getChunk().getPos().toLong();
			if (session.captures.remove(key) && event.getChunk() instanceof LevelChunk chunk) {
				capture(session, (ClientLevel) event.getLevel(), chunk);
			}
			session.loaded.remove(key);
			if (session.updates.contains(key)) {
				submitUpdates(session, (ClientLevel) event.getLevel(), List.of(key));
			}
		}
	}

	static void onLevelUnload(LevelEvent.Unload event) {
		Session session = active;
		if (session != null && event.getLevel() == session.client.get()) {
			active = null;
		}
	}

	public static void blockChanged(ClientLevel level, BlockPos pos) {
		if (!Minecraft.getInstance().isSameThread() || !Config.ENABLED.get()) {
			return;
		}
		Session session = session(level);
		for (int z = (pos.getZ() - 1) >> 4; z <= (pos.getZ() + 1) >> 4; z++) {
			for (int x = (pos.getX() - 1) >> 4; x <= (pos.getX() + 1) >> 4; x++) {
				long key = ChunkPos.asLong(x, z);
				if (session.loaded.contains(key)) {
					session.captures.add(key);
				}
			}
		}
	}

	static void tick(ClientTickEvent.Post event) {
		ClientLevel level = Minecraft.getInstance().level;
		if (level == null) {
			return;
		}
		Session session = session(level);
		if (++session.ticks % 100 == 0) {
			session.loaded.removeIf(key -> loadedChunk(level, key) == null);
		}
		if (!Config.ENABLED.get()) {
			return;
		}
		var captures = session.captures.iterator();
		long stop = System.nanoTime() + 4_000_000;
		for (int i = 0; i < CAPTURE_BATCH && captures.hasNext() && (i == 0 || System.nanoTime() < stop); i++) {
			long key = captures.next();
			captures.remove();
			LevelChunk chunk = loadedChunk(level, key);
			if (chunk != null) {
				capture(session, level, chunk);
			} else {
				session.loaded.remove(key);
			}
		}
		if (session.ticks % 20 == 0 && !session.updates.isEmpty()) {
			List<Long> batch = new ArrayList<>();
			var updates = session.updates.iterator();
			while (updates.hasNext() && batch.size() < UPDATE_BATCH) {
				long key = updates.next();
				Snapshot snapshot = session.snapshots.getIfPresent(key);
				if (snapshot == null || snapshot.applied || !session.loaded.contains(key)) {
					updates.remove();
				} else if (session.ticks >= snapshot.retryAt) {
					updates.remove();
					batch.add(key);
					snapshot.retryAt = session.ticks + snapshot.retryDelay;
					snapshot.retryDelay = Math.min(snapshot.retryDelay * 2, 400);
				}
			}
			session.updates.addAll(batch);
			submitUpdates(session, level, batch);
		}
	}

	static void resourcesReloaded() {
		CANDIDATES.clear();
		Session session = active;
		if (session != null) {
			session.captures.addAll(session.loaded);
		}
	}

	private static Session session(ClientLevel level) {
		Session session = active;
		if (session == null || session.client.get() != level) {
			session = new Session(level);
			active = session;
		}
		return session;
	}

	private static LevelChunk loadedChunk(ClientLevel level, long key) {
		return level.getChunkSource().getChunk(ChunkPos.getX(key), ChunkPos.getZ(key), ChunkStatus.FULL, false);
	}

	private static boolean candidate(BlockState state) {
		return CANDIDATES.computeIfAbsent(state, s -> s.hasBlockEntity() || s.getRenderShape() == RenderShape.MODEL
			&& GATHERS_MODEL_DATA.get(Minecraft.getInstance().getBlockRenderer().getBlockModel(s).getClass()));
	}

	private static void capture(Session session, ClientLevel level, LevelChunk chunk) {
		if (!Config.ENABLED.get()) {
			return;
		}
		Long2ObjectMap<Appearance> models = new Long2ObjectOpenHashMap<>();
		Set<String> payloads = new HashSet<>();
		int weight = 64;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		ChunkPos chunkPos = chunk.getPos();
		LevelChunkSection[] sections = chunk.getSections();
		capture:
		for (int section = 0; section < sections.length; section++) {
			LevelChunkSection blocks = sections[section];
			if (blocks.hasOnlyAir() || !blocks.maybeHas(DynamicModels::candidate)) {
				continue;
			}
			int bottomY = chunk.getSectionYFromSectionIndex(section) << 4;
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					for (int x = 0; x < 16; x++) {
						BlockState state = blocks.getBlockState(x, y, z);
						if (candidate(state)) {
							pos.set(chunkPos.getMinBlockX() + x, bottomY + y, chunkPos.getMinBlockZ() + z);
							Appearance model = capture(level, pos, state);
							if (model != null) {
								int addedWeight = 48 + (payloads.add(model.payload()) ? 64 + model.payload().length() : 0);
								if (weight + addedWeight > MAX_CHUNK_SNAPSHOT_WEIGHT) {
									if (!session.reportedOversize) {
										session.reportedOversize = true;
										Farwheel.LOGGER.warn("Dynamic model snapshot exceeds the chunk budget at {}; remaining blocks use their base models", chunkPos);
									}
									break capture;
								}
								weight += addedWeight;
								models.put(pos.asLong(), model);
							}
						}
					}
				}
			}
		}
		long key = chunkPos.toLong();
		Snapshot previous = session.snapshots.getIfPresent(key);
		if (previous == null ? !models.isEmpty() : !previous.models.equals(models)) {
			session.snapshots.put(key, new Snapshot(models, weight));
			session.updates.add(key);
		} else if (previous != null && !previous.applied) {
			session.updates.add(key);
		}
	}

	private static Appearance capture(ClientLevel level, BlockPos.MutableBlockPos position, BlockState state) {
		BlockPos pos = position.immutable();
		try {
			BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
			ModelData modelData = model.getModelData(level, pos, state, level.getModelData(pos));
			if (modelData == ModelData.EMPTY) {
				return null;
			}
			List<Quad> quads = ModelOverride.capture(level, pos, state, model, modelData, state.hasBlockEntity() ? level.getBlockEntity(pos) : null);
			if (quads.isEmpty()) {
				return null;
			}
			String payload = SavedModel.encode(quads.stream().map(SavedModel.Surface::of).toList());
			return new Appearance(state, PAYLOADS.intern(payload));
		} catch (IOException | RuntimeException error) {
			DynamicModel.reportInvalid("Could not capture the LOD model for " + state + " at " + pos, error);
			return null;
		}
	}

	private static void submitUpdates(Session session, ClientLevel level, List<Long> batch) {
		if (batch.isEmpty() || DhApi.Delayed.worldProxy == null || !DhApi.Delayed.worldProxy.worldLoaded()) {
			return;
		}
		var integrated = Minecraft.getInstance().getSingleplayerServer();
		if (integrated == null) {
			submitUpdates(level, batch);
		} else {
			var dimension = level.dimension();
			integrated.execute(() -> {
				ServerLevel serverLevel = integrated.getLevel(dimension);
				if (active == session && serverLevel != null) {
					session.server = new WeakReference<>(serverLevel);
					submitUpdates(serverLevel, batch);
				}
			});
		}
	}

	private static void submitUpdates(Level level, List<Long> batch) {
		if (!DhApi.Delayed.worldProxy.worldLoaded()) {
			return;
		}
		IDhApiLevelWrapper wrapper = null;
		try {
			if (DhApi.Delayed.worldProxy.getReadOnly()) {
				return;
			}
			for (IDhApiLevelWrapper loaded : DhApi.Delayed.worldProxy.getAllLoadedLevelWrappers()) {
				if (loaded.getWrappedMcObject() == level) {
					wrapper = loaded;
					break;
				}
			}
		} catch (IllegalStateException worldClosed) {
			// DH closed the world after the check. A new level receives its own snapshots.
			Farwheel.LOGGER.debug("DH level closed while submitting model updates", worldClosed);
			return;
		}
		if (wrapper == null) {
			return;
		}
		for (long key : batch) {
			LevelChunk chunk = level instanceof ServerLevel server ? server.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key))
				: loadedChunk((ClientLevel) level, key);
			if (chunk != null) {
				var result = DhApi.Delayed.terrainRepo.overwriteChunkDataAsync(wrapper, new Object[]{chunk, level});
				if (!result.success) {
					Farwheel.LOGGER.debug("DH deferred the model update for {}: {}", chunk.getPos(), result.message);
				}
			}
		}
	}

	public static Snapshot snapshot(ILevelWrapper level, IChunkWrapper chunk) {
		Session session = active;
		if (session == null || !Config.ENABLED.get()) {
			return null;
		}
		Object world = level.getWrappedMcObject();
		if (world != session.client.get() && world != session.server.get()) {
			return null;
		}
		var pos = chunk.getChunkPos();
		return session.snapshots.getIfPresent(ChunkPos.asLong(pos.getX(), pos.getZ()));
	}

	public static boolean needsUpdate(ILevelWrapper level, IChunkWrapper chunk) {
		Snapshot snapshot = snapshot(level, chunk);
		return snapshot != null && !snapshot.applied;
	}
}
