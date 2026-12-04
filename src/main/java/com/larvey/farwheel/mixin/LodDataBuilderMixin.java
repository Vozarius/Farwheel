package com.larvey.farwheel.mixin;

import com.larvey.farwheel.DynamicModel;
import com.larvey.farwheel.DynamicModels;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.dataObjects.transformers.LodDataBuilder;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.misc.IMutableBlockPosWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LodDataBuilder.class, remap = false)
abstract class LodDataBuilderMixin {
	@Inject(method = "createFromChunk", at = @At("HEAD"))
	private static void farwheel$begin(ILevelWrapper level, IChunkWrapper chunk, CallbackInfoReturnable<FullDataSourceV2> cir,
									   @Share("modelSnapshot") LocalRef<DynamicModels.Snapshot> snapshot) {
		snapshot.set(DynamicModels.snapshot(level, chunk));
	}

	// The first two calls find the top of the column. This one reads each block before DH combines equal states.
	@WrapOperation(method = "createFromChunk", at = @At(value = "INVOKE", ordinal = 2,
		target = "Lcom/seibel/distanthorizons/core/wrapperInterfaces/chunk/IChunkWrapper;getBlockState(IIILcom/seibel/distanthorizons/core/wrapperInterfaces/misc/IMutableBlockPosWrapper;Lcom/seibel/distanthorizons/core/wrapperInterfaces/block/IBlockStateWrapper;)Lcom/seibel/distanthorizons/core/wrapperInterfaces/block/IBlockStateWrapper;"))
	private static IBlockStateWrapper farwheel$applyModel(IChunkWrapper chunk, int x, int y, int z, IMutableBlockPosWrapper pos,
			IBlockStateWrapper guess, Operation<IBlockStateWrapper> original, ILevelWrapper level,
			@Share("modelSnapshot") LocalRef<DynamicModels.Snapshot> shared) {
		DynamicModels.Snapshot snapshot = shared.get();
		if (snapshot == null) {
			return original.call(chunk, x, y, z, pos, guess);
		}
		IBlockStateWrapper state = original.call(chunk, x, y, z, pos, DynamicModel.base(guess));
		var chunkPos = chunk.getChunkPos();
		return snapshot.modelAt(state, level, BlockPos.asLong(chunkPos.getMinBlockX() + x, y, chunkPos.getMinBlockZ() + z));
	}

	@Inject(method = "createFromChunk", at = @At("RETURN"))
	private static void farwheel$end(ILevelWrapper level, IChunkWrapper chunk, CallbackInfoReturnable<FullDataSourceV2> cir,
									 @Share("modelSnapshot") LocalRef<DynamicModels.Snapshot> shared) {
		if (shared.get() != null && cir.getReturnValue() != null) {
			shared.get().applied();
		}
	}
}
