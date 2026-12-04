package com.larvey.farwheel.mixin;

import com.larvey.farwheel.DynamicModel;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IBiomeWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = {
	"com.seibel.distanthorizons.common.wrappers.world.ClientLevelWrapper_neoforge",
	"com.seibel.distanthorizons.common.wrappers.world.ClientLevelWrapper"
}, remap = false)
abstract class ClientLevelWrapperMixin {
	// DH's color event uses the canonical BlockState internally. Keep the variant's average color here,
	// while letting DH keep each quad's own color from its baked texture.
	@Inject(method = "getBlockColor", at = @At("HEAD"), cancellable = true)
	private void farwheel$dynamicColor(DhBlockPos pos, IBiomeWrapper biome, FullDataSourceV2 source, IBlockStateWrapper state,
									   boolean allowApiOverride, CallbackInfoReturnable<Integer> cir) {
		Integer color = DynamicModel.color(state);
		if (color != null) {
			cir.setReturnValue(color);
		}
	}

	@Inject(method = "getBlockNeedsPostTinting", at = @At("HEAD"), cancellable = true)
	private void farwheel$keepBakedTint(IBlockStateWrapper state, CallbackInfoReturnable<Boolean> cir) {
		if (DynamicModel.isVariant(state)) {
			cir.setReturnValue(false);
		}
	}
}
