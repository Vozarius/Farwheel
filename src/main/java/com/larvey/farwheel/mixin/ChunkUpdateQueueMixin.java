package com.larvey.farwheel.mixin;

import com.larvey.farwheel.DynamicModels;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.seibel.distanthorizons.core.api.internal.chunkUpdating.ChunkUpdateQueueManager;
import com.seibel.distanthorizons.core.level.IDhLevel;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Arrays;

@Mixin(value = ChunkUpdateQueueManager.class, remap = false)
abstract class ChunkUpdateQueueMixin {
	@Unique private static final Object[] farwheel$chunkLocks = new Object[128];

	static {
		Arrays.setAll(farwheel$chunkLocks, index -> new Object());
	}

	// A material change can leave all the block states in DH's chunk hash identical.
	@ModifyExpressionValue(method = "processQueuedChunkPreUpdate", at = @At(value = "INVOKE",
		target = "Lcom/seibel/distanthorizons/core/config/types/ConfigEntry;get()Ljava/lang/Object;"))
	private Object farwheel$allowMaterialUpdate(Object disableUnchangedChunkCheck, @Local IDhLevel level, @Local IChunkWrapper chunk) {
		return DynamicModels.needsUpdate(level.getLevelWrapper(), chunk) ? Boolean.TRUE : disableUnchangedChunkCheck;
	}

	@WrapOperation(method = "processChunkUpdate", at = @At(value = "INVOKE",
		target = "Lcom/seibel/distanthorizons/core/level/IDhLevel;updateChunkAsync(Lcom/seibel/distanthorizons/core/wrapperInterfaces/chunk/IChunkWrapper;I)V"))
	private void farwheel$orderChunkWrites(IDhLevel level, IChunkWrapper chunk, int hash, Operation<Void> original) {
		int index = chunk.getChunkPos().hashCode() & (farwheel$chunkLocks.length - 1);
		synchronized (farwheel$chunkLocks[index]) {
			original.call(level, chunk, hash);
		}
	}
}
