package com.larvey.farwheel.copycats;

import com.copycatsplus.copycats.foundation.copycat.ICopycatBlock;
import com.larvey.farwheel.DhQuads;
import com.larvey.farwheel.DynamicModel;
import dev.engine_room.flywheel.lib.util.RendererReloadCache;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;

import java.util.List;

/** Copycats+ blocks only get a model from their block entity's data */
public class CopycatsFixes {
	record DefaultMaterial(int[] pixels, int color) {}

	static final RendererReloadCache<BlockState, DefaultMaterial> DEFAULT_MATERIAL = new RendererReloadCache<>(CopycatsFixes::defaultMaterial);

	public static boolean takesOver(BlockState blockState) {
		return blockState.getBlock() instanceof ICopycatBlock;
	}

	/** Use the baked model's default material when DH only has the copycat's block state. */
	private static DefaultMaterial defaultMaterial(BlockState state) {
		Minecraft minecraft = Minecraft.getInstance();
		var model = minecraft.getBlockRenderer().getBlockModel(state);
		var level = minecraft.level;
		BlockPos pos = new BlockPos(0, 10000, 0);
		var entity = state.getBlock() instanceof EntityBlock block ? block.newBlockEntity(pos, state) : null;
		ModelData data = ModelData.EMPTY;
		if (entity != null && level != null) {
			entity.setLevel(level);
			data = model.getModelData(level, pos, state, entity.getModelData());
		}
		synchronized (DhQuads.ATLAS_LOCK) {
			int[] pixels = DhQuads.spritePixels(model.getParticleIcon(data));
			return new DefaultMaterial(pixels, DynamicModel.averageColor(List.of(pixels), false));
		}
	}
}
