package com.larvey.farwheel;

import com.larvey.farwheel.copycats.CopycatsFixes;
import com.larvey.farwheel.create.CreateFixes;
import com.larvey.farwheel.mixin.ModelBlockRendererAccess;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiDirection;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBlockModelOverrideEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.objects.render.DhApiModelQuad;
import dev.engine_room.flywheel.api.model.Model;
import dev.engine_room.flywheel.lib.instance.ColoredLitInstance;
import dev.engine_room.flywheel.lib.memory.MemoryBlock;
import dev.engine_room.flywheel.lib.vertex.FullVertexView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.FastColor;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Swaps DH's model for the block model plus its Flywheel parts */
public class ModelOverride extends DhApiBlockModelOverrideEvent {
	private static final Direction[] SIDES = {Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, null};

	/** Builds the DH model for one block state */
	@Override
	public void onBlockModelOverridden(DhApiEventParam<EventParam> event) {
		if (!Config.ENABLED.get()) {
			return;
		}
		DynamicModel.Rendered rendered = DynamicModel.rendered(event.value.getBlockStateWrapper());
		if (rendered != null) {
			replaceQuads(event.value, rendered.quads());
			return;
		}
		if (!(event.value.getBlockStateWrapper().getWrappedMcObject() instanceof BlockState blockState)) {
			return;
		}
		ClientLevel level = Minecraft.getInstance().level;
		if (level == null) {
			return;
		}
		// Speedometer needs a level and pos to get its quads
		BlockEntity blockEntity = blockState.getBlock() instanceof EntityBlock block
			? block.newBlockEntity(new BlockPos(0, 10000, 0), blockState) : null;
		if (blockEntity != null) {
			// Speedometer needs a level and pos to get its quads
			blockEntity.setLevel(level);
		}
		ModelData modelData = blockEntity == null ? ModelData.EMPTY : blockEntity.getModelData();
		BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(blockState);
		// Copycats+ only finishes its model data with a level, like the game does
		if (blockEntity != null && ModList.get().isLoaded("copycats") && CopycatsFixes.takesOver(blockState)) {
			modelData = model.getModelData(level, blockEntity.getBlockPos(), blockState, modelData);
		}
		List<Quad> quads = new ArrayList<>();
		if (blockState.getRenderShape() == RenderShape.MODEL) {
			addBakedQuads(quads, blockState, model, modelData, null, null, null, RandomSource.create(), blockState.getSeed(BlockPos.ZERO));
		}
		List<DhApiModelQuad> modelQuads;
		synchronized (DhQuads.ATLAS_LOCK) {
			addVisualQuads(quads, new VisualRecorder(blockState, blockEntity), model, modelData);
			fixCreateQuads(blockState, quads);
			modelQuads = mergeIfAllowed(blockState, quads).stream().map(DhQuads::modelQuad).toList();
		}
		replaceQuads(event.value, modelQuads);
	}

	/** Uses the same seed, model data and layer queries as the normal chunk renderer. */
	static @Nullable List<Quad> capture(BlockAndTintGetter view, BlockPos pos, BlockState state, BakedModel model, ModelData data, BlockEntity entity) {
		List<Quad> quads = new ArrayList<>();
		if (state.getRenderShape() == RenderShape.MODEL) {
			long seed = state.getSeed(pos);
			RandomSource random = RandomSource.create(seed);
			for (RenderType layer : model.getRenderTypes(state, random, data)) {
				addBakedQuads(quads, state, model, data, view, pos, layer, random, seed);
			}
		}
		VisualRecorder recorder = new VisualRecorder(state, entity, false);
		if (recorder.deferred()) {
			return null;
		}
		addVisualQuads(quads, recorder, model, data);
		fixCreateQuads(state, quads);
		return quads;
	}

	private static void addBakedQuads(List<Quad> quads, BlockState state, BakedModel model, ModelData data,
									 BlockAndTintGetter view, BlockPos pos, RenderType layer, RandomSource random, long seed) {
		Quad.Alpha alpha = layer == null ? Quad.Alpha.LEGACY
			: layer == RenderType.solid() ? Quad.Alpha.OPAQUE
			: layer == RenderType.cutout() || layer == RenderType.cutoutMipped() ? Quad.Alpha.CUTOUT : Quad.Alpha.TRANSLUCENT;
		QuadTint tint = null;
		for (Direction side : SIDES) {
			EDhApiDirection sideCull = side == null ? null : EDhApiDirection.valueOf(side.name());
			random.setSeed(seed);
			for (BakedQuad baked : model.getQuads(state, side, random, data, layer)) {
				Vector3f[] corners = new Vector3f[4];
				Vector2f[] uvs = new Vector2f[4];
				int[] vertices = baked.getVertices();
				TextureAtlasSprite sprite = baked.getSprite();
				for (int corner = 0; corner < 4; corner++) {
					int vertex = corner * 8;
					corners[corner] = new Vector3f(Float.intBitsToFloat(vertices[vertex]), Float.intBitsToFloat(vertices[vertex + 1]), Float.intBitsToFloat(vertices[vertex + 2]));
					uvs[corner] = new Vector2f(sprite.getUOffset(Float.intBitsToFloat(vertices[vertex + 4])), sprite.getVOffset(Float.intBitsToFloat(vertices[vertex + 5])));
				}
				EDhApiDirection cull = side == null && view == null ? DhQuads.cullSide(corners) : sideCull;
				if (view == null) {
					int color = baked.isTinted() ? FastColor.ARGB32.opaque(Minecraft.getInstance().getBlockColors().getColor(state, null, null, baked.getTintIndex())) : -1;
					quads.add(new Quad(corners, uvs, sprite, color, cull));
				} else {
					int color = -1;
					if (baked.isTinted()) {
						if (tint == null) {
							tint = new QuadTint();
						}
						color = tint.resolve(baked, state, view, pos);
					}
					int first = FastColor.ARGB32.multiply(color, FastColor.ABGR32.fromArgb32(vertices[3]));
					int[] colors = null;
					if (vertices[3] != vertices[11] || vertices[3] != vertices[19] || vertices[3] != vertices[27]) {
						int second = FastColor.ARGB32.multiply(color, FastColor.ABGR32.fromArgb32(vertices[11]));
						int third = FastColor.ARGB32.multiply(color, FastColor.ABGR32.fromArgb32(vertices[19]));
						int fourth = FastColor.ARGB32.multiply(color, FastColor.ABGR32.fromArgb32(vertices[27]));
						if (first != second || first != third || first != fourth) {
							colors = new int[]{first, second, third, fourth};
						}
					}
					quads.add(new Quad(corners, uvs, sprite, first, cull, List.of(), alpha, colors));
				}
			}
		}
	}

	private static void addVisualQuads(List<Quad> quads, VisualRecorder recorder, BakedModel model, ModelData modelData) {
		if (recorder.instances.isEmpty()) {
			return;
		}
		// Fallback when the texture isn't in an atlas
		TextureAtlasSprite particle = model.getParticleIcon(modelData);
		for (int i = 0; i < recorder.instances.size(); i++) {
			if (!recorder.instances.get(i).handle().isVisible()) {
				continue;
			}
			Matrix4f placement = Placement.matrix(recorder.instances.get(i));
			if (placement == null) {
				continue;
			}
			Vector2f uvShift = Placement.uvShift(recorder.instances.get(i));
			int instanceColor = recorder.instances.get(i) instanceof ColoredLitInstance colored ? FastColor.ARGB32.color(255, Byte.toUnsignedInt(colored.red), Byte.toUnsignedInt(colored.green), Byte.toUnsignedInt(colored.blue)) : -1;
			for (Model.ConfiguredMesh configuredMesh : recorder.models.get(i).meshes()) {
				// Don't load missing textures
				@SuppressWarnings("resource")
				AbstractTexture texture = Minecraft.getInstance().getTextureManager().getTexture(configuredMesh.material().texture(), MissingTextureAtlasSprite.getTexture());
				TextureAtlas atlas = texture instanceof TextureAtlas textureAtlas ? textureAtlas : null;
				int vertexCount = configuredMesh.mesh().vertexCount();
				MemoryBlock memory = MemoryBlock.malloc(vertexCount * FullVertexView.STRIDE);
				try {
					FullVertexView vertices = new FullVertexView();
					vertices.ptr(memory.ptr());
					vertices.vertexCount(vertexCount);
					configuredMesh.mesh().write(vertices);
					for (int quad = 0; quad < vertexCount; quad += 4) {
						// Find the sprite from the middle of the quad
						float centerU = (vertices.u(quad) + vertices.u(quad + 1) + vertices.u(quad + 2) + vertices.u(quad + 3)) / 4 + uvShift.x;
						float centerV = (vertices.v(quad) + vertices.v(quad + 1) + vertices.v(quad + 2) + vertices.v(quad + 3)) / 4 + uvShift.y;
						TextureAtlasSprite sprite = atlas == null ? null : DhQuads.findSprite(atlas, centerU, centerV);
						Vector3f[] corners = new Vector3f[4];
						Vector2f[] uvs = new Vector2f[4];
						for (int corner = 0; corner < 4; corner++) {
							corners[corner] = new Vector3f(vertices.x(quad + corner), vertices.y(quad + corner), vertices.z(quad + corner)).mulPosition(placement);
							uvs[corner] = sprite == null
								? new Vector2f(vertices.u(quad + corner), vertices.v(quad + corner))
								: new Vector2f(sprite.getUOffset(vertices.u(quad + corner) + uvShift.x), sprite.getVOffset(vertices.v(quad + corner) + uvShift.y));
						}
						int vertexColor = FastColor.ARGB32.color(255, (int) (vertices.r(quad) * 255), (int) (vertices.g(quad) * 255), (int) (vertices.b(quad) * 255));
						quads.add(new Quad(corners, uvs, sprite == null ? particle : sprite, FastColor.ARGB32.multiply(vertexColor, instanceColor), DhQuads.cullSide(corners)));
					}
				} finally {
					memory.free();
				}
			}
		}

	}

	private static void fixCreateQuads(BlockState blockState, List<Quad> quads) {
		if (ModList.get().isLoaded("create")) {
			quads.removeIf(quad -> !CreateFixes.keepsQuad(blockState, quad));
			quads.replaceAll(quad -> CreateFixes.fixQuad(blockState, quad));
		}

	}

	private static void replaceQuads(EventParam event, List<DhApiModelQuad> quads) {
		// Clear last so DH keeps its model if something breaks
		event.clearQuads();
		quads.forEach(event::addQuad);
	}

	/** Runs the vanilla tint hook, including renderer mixins that inspect the original quad. */
	private static final class QuadTint implements VertexConsumer {
		private final PoseStack.Pose pose = new PoseStack().last();
		private int color;

		int resolve(BakedQuad quad, BlockState state, BlockAndTintGetter view, BlockPos pos) {
			color = -1;
			ModelBlockRendererAccess renderer = (ModelBlockRendererAccess) Minecraft.getInstance().getBlockRenderer().getModelRenderer();
			renderer.farwheel$putQuadData(view, state, pos, this, pose, quad, 1, 1, 1, 1, 0, 0, 0, 0, 0);
			return color;
		}

		@Override
		public void putBulkData(PoseStack.Pose pose, BakedQuad quad, float[] brightness, float red, float green, float blue,
								float alpha, int[] light, int overlay, boolean readAlpha) {
			color = FastColor.ARGB32.colorFromFloat(alpha, red, green, blue);
		}

		@Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
		@Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
		@Override public VertexConsumer setUv(float u, float v) { return this; }
		@Override public VertexConsumer setUv1(int u, int v) { return this; }
		@Override public VertexConsumer setUv2(int u, int v) { return this; }
		@Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
	}

	/** Never merge vanilla blocks */
	private static List<Quad> mergeIfAllowed(BlockState blockState, List<Quad> quads) {
		boolean vanillaBlock = BuiltInRegistries.BLOCK.getKey(blockState.getBlock()).getNamespace().equals("minecraft");
		return vanillaBlock ? quads : QuadMerger.merge(quads, Config.MODEL_MERGING.get());
	}
}
