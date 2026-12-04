package com.larvey.farwheel.mixin;

import com.larvey.farwheel.DynamicModel;
import com.seibel.distanthorizons.core.dependencyInjection.SingletonInjector;
import com.seibel.distanthorizons.core.wrapperInterfaces.IWrapperFactory;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import java.util.Objects;

@Pseudo
@Mixin(targets = {
	"com.seibel.distanthorizons.common.wrappers.block.BlockStateWrapper_neoforge",
	"com.seibel.distanthorizons.common.wrappers.block.BlockStateWrapper"
}, remap = false)
abstract class BlockStateWrapperMixin implements DynamicModel.State {
	@Shadow(remap = false) private String serialString;
	@Shadow(remap = false) @Final @Mutable private int hashCode;
	@Unique private IBlockStateWrapper farwheel$base;
	@Unique private String farwheel$payload;

	@Override public IBlockStateWrapper farwheel$base() { return farwheel$base; }
	@Override public String farwheel$payload() { return farwheel$payload; }

	@Override
	public void farwheel$setModel(IBlockStateWrapper base, String serial, String payload) {
		farwheel$base = base;
		farwheel$payload = payload;
		serialString = serial;
		hashCode = Objects.hash(serial);
	}

	@Inject(method = "deserialize", at = @At("HEAD"), cancellable = true)
	private static void farwheel$readModel(String serial, ILevelWrapper level, CallbackInfoReturnable<IBlockStateWrapper> cir) throws IOException {
		String marker = DynamicModel.paletteMarker();
		int start = serial.indexOf(marker);
		if (start >= 0) {
			// Keep variant keys out of DH's global cache of canonical Minecraft states.
			IBlockStateWrapper base = SingletonInjector.INSTANCE.get(IWrapperFactory.class)
				.deserializeBlockStateWrapper(serial.substring(0, start), level);
			cir.setReturnValue(DynamicModel.variant(base, level, serial.substring(start + marker.length())));
		}
	}
}
