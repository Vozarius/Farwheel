package com.larvey.farwheel.mixin;

import com.larvey.farwheel.DynamicModels;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.client.model.data.ModelDataManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ModelDataManager.class, remap = false)
abstract class ModelDataManagerMixin {
	@Inject(method = "requestRefresh", at = @At("TAIL"))
	private void farwheel$modelDataChanged(BlockEntity blockEntity, CallbackInfo ci) {
		if (blockEntity.getLevel() instanceof ClientLevel level) {
			DynamicModels.blockChanged(level, blockEntity.getBlockPos());
		}
	}
}
