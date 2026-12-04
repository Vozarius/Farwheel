package com.larvey.farwheel.mixin;

import com.larvey.farwheel.DynamicModel;
import com.seibel.distanthorizons.core.dataObjects.render.textures.BlockRenderRegistry;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = BlockRenderRegistry.class, remap = false)
abstract class BlockRenderRegistryMixin {
	@ModifyVariable(method = "getOrRegisterBlockStateSetId", at = @At("HEAD"), argsOnly = true)
	private IBlockStateWrapper farwheel$renderState(IBlockStateWrapper state) {
		return DynamicModel.renderState(state);
	}

	@ModifyVariable(method = "usesModel", at = @At("HEAD"), argsOnly = true)
	private static IBlockStateWrapper farwheel$modelState(IBlockStateWrapper state) {
		return DynamicModel.renderState(state);
	}

	@Inject(method = "clear", at = @At("TAIL"))
	private void farwheel$clearDynamicModels(CallbackInfo ci) {
		DynamicModel.clearRenderCache();
	}
}
