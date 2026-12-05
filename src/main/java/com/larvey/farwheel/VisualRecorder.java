package com.larvey.farwheel;

import com.larvey.farwheel.create.CreateFixes;
import dev.engine_room.flywheel.api.instance.Instance;
import dev.engine_room.flywheel.api.instance.InstanceHandle;
import dev.engine_room.flywheel.api.instance.InstanceType;
import dev.engine_room.flywheel.api.instance.Instancer;
import dev.engine_room.flywheel.api.instance.InstancerProvider;
import dev.engine_room.flywheel.api.model.Model;
import dev.engine_room.flywheel.api.visualization.BlockEntityVisualizer;
import dev.engine_room.flywheel.api.visualization.VisualEmbedding;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.api.visualization.VisualizerRegistry;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/** Fakes a Flywheel context so we can grab a visual's instances */
public class VisualRecorder {
	private static final ReentrantLock VISUALIZER_LOCK = new ReentrantLock();
	public final List<Instance> instances = new ArrayList<>();
	public final List<Model> models = new ArrayList<>();
	private boolean deferred;

	/** Builds the visual and saves every instance and its model */
	public VisualRecorder(BlockState blockState, BlockEntity blockEntity) {
		this(blockState, blockEntity, true);
	}

	VisualRecorder(BlockState blockState, BlockEntity blockEntity, boolean wait) {
		Vec3i origin = blockEntity == null ? Vec3i.ZERO : blockEntity.getBlockPos();
		VisualizationContext context = new VisualizationContext() {
			@Override
			public InstancerProvider instancerProvider() {
				return new InstancerProvider() {
					@Override
					public <I extends Instance> Instancer<I> instancer(InstanceType<I> type, Model model, int bias) {
						return new Instancer<I>() {
							@Override
							public I createInstance() {
								// Static models never update, so the handle only remembers if it's hidden
								I instance = type.create(new InstanceHandle() {
									private boolean visible = true;

									@Override public void setChanged() {}
									@Override public void setDeleted() {}
									@Override public void setVisible(boolean visible) { this.visible = visible; }
									@Override public boolean isVisible() { return visible; }
								});
								instances.add(instance);
								models.add(model);
								return instance;
							}

							@Override
							public void stealInstance(I instance) {}
						};
					}
				};
			}

			// Keeps positions relative to the block
			@Override
			public Vec3i renderOrigin() {
				return origin;
			}

			// Only contraptions use this
			@Override
			public VisualEmbedding createEmbedding(Vec3i renderOrigin) {
				return null;
			}
		};
		if (blockEntity != null) {
			@SuppressWarnings("unchecked")
			BlockEntityVisualizer<BlockEntity> visualizer = (BlockEntityVisualizer<BlockEntity>) VisualizerRegistry.getVisualizer(blockEntity.getType());
			if (visualizer != null) {
				// DH workers serialize visual creation. The client can retry on its next capture slice.
				if (wait) {
					VISUALIZER_LOCK.lock();
				} else if (!VISUALIZER_LOCK.tryLock()) {
					deferred = true;
					return;
				}
				try {
					visualizer.createVisual(context, blockEntity, 0);
				} finally {
					VISUALIZER_LOCK.unlock();
				}
			}
		}
		// Keeps Create optional
		if (ModList.get().isLoaded("create")) {
			CreateFixes.addParts(context.instancerProvider(), blockState);
		}
	}

	boolean deferred() {
		return deferred;
	}
}
