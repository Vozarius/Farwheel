package com.larvey.farwheel.mixin;

import com.larvey.farwheel.DhQuads;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(TextureAtlas.class)
abstract class TextureAtlasMixin {
	@WrapMethod(method = "upload")
	private void farwheel$upload(SpriteLoader.Preparations preparations, Operation<Void> original) {
		synchronized (DhQuads.ATLAS_LOCK) {
			original.call(preparations);
		}
	}

	@WrapMethod(method = "clearTextureData")
	private void farwheel$clearTextureData(Operation<Void> original) {
		synchronized (DhQuads.ATLAS_LOCK) {
			original.call();
		}
	}
}
