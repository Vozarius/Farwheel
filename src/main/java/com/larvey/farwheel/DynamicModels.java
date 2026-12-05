package com.larvey.farwheel;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.Util;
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
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Captures client model data on its owning thread before DH converts a chunk to its palette. */
public final class DynamicModels {
	private static final long CAPTURE_BUDGET_NANOS = 1_000_000;
	private static final long CAPTURE_INTERVAL_NANOS = 40_000_000;
	private static final int ENCODE_BATCH = 32;
	private static final int UPDATE_BATCH = 4;
	private static final int MAX_CHUNK_SNAPSHOT_WEIGHT = 2 * 1024 * 1024;
	private static final Cache<List<SavedModel.Surface>, String> ENCODED = CacheBuilder.newBuilder()
		.maximumWeight(8 * 1024 * 1024)
		.weigher((List<SavedModel.Surface> surfaces, String payload) -> 128 + surfaces.size() * 384 + payload.length() * 2)
		.build();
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
	private record Sample(long pos, BlockState state, List<SavedModel.Surface> surfaces) {}

	/** The client walks the chunk. A single worker encodes each detached batch before the walk resumes. */
	private static final class Capture {
		final long key;
		final Long2ObjectMap<Appearance> models = new Long2ObjectOpenHashMap<>();
		final Set<String> payloads = new HashSet<>();
		final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int section;
		int index;
		int weight = 64;
		boolean finished;
		boolean tooLarge;
		boolean discard;
		CompletableFuture<Void> encoding;

		Capture(long key) {
			this.key = key;
		}

		boolean read(ClientLevel level, LevelChunk chunk, long deadline) {
			List<Sample> batch = new ArrayList<>();
			LevelChunkSection[] sections = chunk.getSections();
			int minX = chunk.getPos().getMinBlockX(), minZ = chunk.getPos().getMinBlockZ();
			boolean deferred = false;
			scan:
			while (section < sections.length && batch.size() < ENCODE_BATCH && System.nanoTime() - deadline < 0) {
				LevelChunkSection blocks = sections[section];
				if (index == 0 && (blocks.hasOnlyAir() || !blocks.maybeHas(DynamicModels::candidate))) {
					section++;
					continue;
				}
				int bottomY = chunk.getSectionYFromSectionIndex(section) << 4;
				// Check the deadline after every model query and between short runs of ordinary block states.
				for (int end = Math.min(4096, index + 64); index < end;) {
					int x = index & 15, z = (index >> 4) & 15, y = index++ >> 8;
					BlockState state = blocks.getBlockState(x, y, z);
					if (candidate(state)) {
						pos.set(minX + x, bottomY + y, minZ + z);
						List<SavedModel.Surface> surfaces = sample(level, pos, state);
						if (surfaces == null) {
							index--;
							deferred = true;
							break scan;
						}
						if (!surfaces.isEmpty()) {
							batch.add(new Sample(pos.asLong(), state, surfaces));
						}
						if (batch.size() == ENCODE_BATCH || System.nanoTime() - deadline >= 0) {
							break;
						}
					}
				}
				if (index == 4096) {
					index = 0;
					section++;
				}
			}
			finished = section == sections.length;
			if (!batch.isEmpty()) {
				encoding = CompletableFuture.runAsync(() -> encode(batch), Util.backgroundExecutor());
			}
			return deferred || encoding != null;
		}

		private void encode(List<Sample> batch) {
			for (Sample sample : batch) {
				String payload = ENCODED.asMap().computeIfAbsent(sample.surfaces(), surfaces -> {
					try {
						return SavedModel.encode(surfaces);
					} catch (IOException error) {
						DynamicModel.reportInvalid("Could not save the LOD model for " + sample.state() + " at " + BlockPos.of(sample.pos()), error);
						return "";
					}
				});
				if (!payload.isEmpty()) {
					int addedWeight = 48 + (payloads.add(payload) ? 64 + payload.length() : 0);
					if (weight + addedWeight > MAX_CHUNK_SNAPSHOT_WEIGHT) {
						tooLarge = true;
						return;
					}
					weight += addedWeight;
					models.put(sample.pos(), new Appearance(sample.state(), payload));
				}
			}
		}
	}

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
		Capture capture;
		long captureAfter;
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
			session.captures.remove(key);
			if (session.capture != null && session.capture.key == key && !session.capture.finished) {
				session.capture.discard = true;
			}
			session.loaded.remove(key);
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
		captureSlice(session, level);
		if (session.ticks % 5 == 0 && !session.updates.isEmpty()) {
			List<Long> batch = new ArrayList<>(UPDATE_BATCH);
			List<Long> retries = new ArrayList<>(UPDATE_BATCH);
			var updates = session.updates.iterator();
			while (updates.hasNext() && batch.size() < UPDATE_BATCH) {
				long key = updates.next();
				Snapshot snapshot = session.snapshots.getIfPresent(key);
				if (snapshot == null || snapshot.applied) {
					updates.remove();
				} else if (!session.loaded.contains(key) || session.ticks >= snapshot.retryAt) {
					updates.remove();
					batch.add(key);
					if (session.loaded.contains(key)) {
						retries.add(key);
						snapshot.retryAt = session.ticks + snapshot.retryDelay;
						snapshot.retryDelay = Math.min(snapshot.retryDelay * 2, 400);
					}
				}
			}
			session.updates.addAll(retries);
			submitUpdates(session, level, batch);
		}
	}

	static void resourcesReloaded() {
		CANDIDATES.clear();
		Session session = active;
		if (session != null) {
			if (session.capture != null) {
				session.capture.discard = true;
			}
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

	private static void captureSlice(Session session, ClientLevel level) {
		if (session.capture == null && session.captures.isEmpty()) {
			return;
		}
		long start = System.nanoTime();
		if (session.captureAfter != 0 && start - session.captureAfter < 0) {
			return;
		}
		// Catch-up ticks in a single frame share this budget.
		session.captureAfter = start + CAPTURE_INTERVAL_NANOS;
		long deadline = start + CAPTURE_BUDGET_NANOS;
		while (System.nanoTime() - deadline < 0) {
			Capture capture = session.capture;
			if (capture == null) {
				var captures = session.captures.iterator();
				if (!captures.hasNext()) {
					return;
				}
				capture = new Capture(captures.next());
				captures.remove();
				session.capture = capture;
			}
			if (capture.encoding != null) {
				if (!capture.encoding.isDone()) {
					return;
				}
				try {
					capture.encoding.join();
				} catch (CompletionException error) {
					DynamicModel.reportInvalid("Could not finish saving the LOD models at " + new ChunkPos(capture.key), error);
					capture.discard = true;
				}
				capture.encoding = null;
			}
			if (capture.discard || capture.finished || capture.tooLarge) {
				if (!capture.discard) {
					publish(session, capture);
				}
				session.capture = null;
				continue;
			}
			LevelChunk chunk = loadedChunk(level, capture.key);
			if (chunk == null) {
				session.loaded.remove(capture.key);
				session.capture = null;
				continue;
			}
			if (capture.read(level, chunk, deadline)) {
				return;
			}
		}
	}

	private static void publish(Session session, Capture capture) {
		if (capture.tooLarge && !session.reportedOversize) {
			session.reportedOversize = true;
			Farwheel.LOGGER.warn("Dynamic model snapshot exceeds the chunk budget at {}; remaining blocks use their base models", new ChunkPos(capture.key));
		}
		Snapshot previous = session.snapshots.getIfPresent(capture.key);
		if (previous == null ? !capture.models.isEmpty() : !previous.models.equals(capture.models)) {
			session.snapshots.put(capture.key, new Snapshot(capture.models, capture.weight));
			session.updates.add(capture.key);
		} else if (previous != null && !previous.applied) {
			session.updates.add(capture.key);
		}
	}

	private static @Nullable List<SavedModel.Surface> sample(ClientLevel level, BlockPos.MutableBlockPos position, BlockState state) {
		BlockPos pos = position.immutable();
		try {
			BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
			ModelData modelData = model.getModelData(level, pos, state, level.getModelData(pos));
			if (modelData == ModelData.EMPTY) {
				return List.of();
			}
			List<Quad> quads = ModelOverride.capture(level, pos, state, model, modelData, state.hasBlockEntity() ? level.getBlockEntity(pos) : null);
			if (quads == null) {
				return null;
			}
			return quads.isEmpty() || quads.size() > SavedModel.MAX_QUADS
				? List.of() : quads.stream().map(SavedModel.Surface::of).toList();
		} catch (RuntimeException error) {
			DynamicModel.reportInvalid("Could not capture the LOD model for " + state + " at " + pos, error);
			return List.of();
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
