package com.larvey.farwheel.mixin;

import com.larvey.farwheel.DynamicModels;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
	@Inject(method = "sendBlockUpdated", at = @At("TAIL"))
	private void farwheel$blockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags, CallbackInfo ci) {
		DynamicModels.blockChanged((ClientLevel) (Object) this, pos);
	}

	@Inject(method = "setBlocksDirty", at = @At("TAIL"))
	private void farwheel$blocksDirty(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
		DynamicModels.blockChanged((ClientLevel) (Object) this, pos);
	}
}
