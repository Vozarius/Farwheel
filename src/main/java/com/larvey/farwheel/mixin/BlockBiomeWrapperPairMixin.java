package com.larvey.farwheel.mixin;

import com.larvey.farwheel.DynamicModel;
import com.seibel.distanthorizons.core.dataObjects.BlockBiomeWrapperPair;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IBiomeWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BlockBiomeWrapperPair.class, remap = false)
abstract class BlockBiomeWrapperPairMixin {
	@Mixin(value = BlockBiomeWrapperPair.class, remap = false)
	public interface Factory {
		@Invoker("<init>")
		static BlockBiomeWrapperPair farwheel$newPair(IBiomeWrapper biome, IBlockStateWrapper state) {
			throw new AssertionError();
		}
	}

	@Inject(method = "get", at = @At("HEAD"), cancellable = true)
	private static void farwheel$skipGlobalPool(IBlockStateWrapper state, IBiomeWrapper biome, CallbackInfoReturnable<BlockBiomeWrapperPair> cir) {
		if (DynamicModel.isVariant(state)) {
			cir.setReturnValue(Factory.farwheel$newPair(biome, state));
		}
	}
}
