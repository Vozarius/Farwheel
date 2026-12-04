package com.larvey.farwheel.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ModelBlockRenderer.class)
public interface ModelBlockRendererAccess {
	@Invoker("putQuadData")
	void farwheel$putQuadData(BlockAndTintGetter view, BlockState state, BlockPos pos, VertexConsumer consumer, PoseStack.Pose pose,
							  BakedQuad quad, float b0, float b1, float b2, float b3, int l0, int l1, int l2, int l3, int overlay);
}
