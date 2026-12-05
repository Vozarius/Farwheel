package com.larvey.farwheel;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiDirection;
import com.seibel.distanthorizons.api.objects.render.DhApiModelQuad;
import dev.engine_room.flywheel.lib.util.RendererReloadCache;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.FastColor;
import org.joml.Vector2f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Turns our quads into DH quads */
public class DhQuads {
	/** Atlas images must stay alive while a DH worker samples a sprite. */
	public static final Object ATLAS_LOCK = new Object();
	/** A point on one of an original quad's triangles */
	private record Spot(Quad original, int[] triangle, float[] weights) {}

	// How DH splits a quad
	private static final int[][] TRIANGLES = {{0, 1, 2}, {2, 3, 0}};
	// Flywheel clears this on reload
	private static final RendererReloadCache<TextureAtlas, Map<Integer, List<TextureAtlasSprite>>> SPRITE_GRIDS = new RendererReloadCache<>(DhQuads::buildSpriteGrid);

	/** Finds the sprite at an atlas UV */
	public static TextureAtlasSprite findSprite(TextureAtlas atlas, float u, float v) {
		List<TextureAtlasSprite> spritesInCell = SPRITE_GRIDS.get(atlas).getOrDefault(cellKey(cell(u), cell(v)), List.of());
		for (TextureAtlasSprite sprite : spritesInCell) {
			if (u >= sprite.getU0() && u <= sprite.getU1() && v >= sprite.getV0() && v <= sprite.getV1()) {
				return sprite;
			}
		}
		return null;
	}

	/** Grid so lookups only check a few sprites */
	private static Map<Integer, List<TextureAtlasSprite>> buildSpriteGrid(TextureAtlas atlas) {
		Map<Integer, List<TextureAtlasSprite>> spriteGrid = new HashMap<>();
		for (TextureAtlasSprite sprite : atlas.getTextures().values()) {
			for (int cellU = cell(sprite.getU0()); cellU <= cell(sprite.getU1()); cellU++) {
				for (int cellV = cell(sprite.getV0()); cellV <= cell(sprite.getV1()); cellV++) {
					spriteGrid.computeIfAbsent(cellKey(cellU, cellV), key -> new ArrayList<>()).add(sprite);
				}
			}
		}
		return spriteGrid;
	}

	/** Which grid cell a UV is in */
	private static int cell(float uv) {
		return (int) (uv * 256);
	}

	/** Map key for a cell */
	private static int cellKey(int cellU, int cellV) {
		return cellU * 1000 + cellV;
	}

	/** Which side the quad sits flat on, if any */
	public static EDhApiDirection cullSide(Vector3f[] corners) {
		Vector3f normal = new Vector3f(corners[2]).sub(corners[0]).cross(new Vector3f(corners[3]).sub(corners[1]));
		for (EDhApiDirection side : EDhApiDirection.values()) {
			// Positive sides are at 1
			float plane = side.x + side.y + side.z > 0 ? 1 : 0;
			boolean onSide = normal.dot(side.x, side.y, side.z) > 0;
			for (Vector3f corner : corners) {
				onSide &= Math.abs(corner.dot(side.x, side.y, side.z) - plane) < 0.001f
					&& corner.x > -0.001f && corner.x < 1.001f
					&& corner.y > -0.001f && corner.y < 1.001f
					&& corner.z > -0.001f && corner.z < 1.001f;
			}
			if (onSide) {
				return side;
			}
		}
		return null;
	}

	/** Bakes the texture into DH's 16x16 tile */
	public static DhApiModelQuad modelQuad(Quad quad) {
		float[] x = new float[4];
		float[] y = new float[4];
		float[] z = new float[4];
		for (int corner = 0; corner < 4; corner++) {
			x[corner] = quad.corners()[corner].x;
			y[corner] = quad.corners()[corner].y;
			z[corner] = quad.corners()[corner].z;
		}
		// Painted tiles cover the whole quad
		if (quad.isPainted() || quad.cornerColors() != null) {
			float[] tileU = {0, 0, 1, 1};
			float[] tileV = {0, 1, 1, 0};
			return new DhApiModelQuad(x, y, z, tileU, tileV, paintedPixels(quad), quad.cullSide());
		}
		float[] u = new float[4];
		float[] v = new float[4];
		for (int corner = 0; corner < 4; corner++) {
			u[corner] = quad.uvs()[corner].x;
			v[corner] = quad.uvs()[corner].y;
		}
		TextureAtlasSprite sprite = quad.sprite();
		// Crop to just the part of the sprite we use
		float minU = Math.min(Math.min(u[0], u[1]), Math.min(u[2], u[3]));
		float maxU = Math.max(Math.max(u[0], u[1]), Math.max(u[2], u[3]));
		float minV = Math.min(Math.min(v[0], v[1]), Math.min(v[2], v[3]));
		float maxV = Math.max(Math.max(v[0], v[1]), Math.max(v[2], v[3]));
		float[] tileU = new float[4];
		float[] tileV = new float[4];
		for (int corner = 0; corner < 4; corner++) {
			// Don't divide by zero
			tileU[corner] = maxU > minU ? (u[corner] - minU) / (maxU - minU) : 0;
			tileV[corner] = maxV > minV ? (v[corner] - minV) / (maxV - minV) : 0;
		}
		int[] pixels = new int[256];
		for (int pixelX = 0; pixelX < 16; pixelX++) {
			for (int pixelY = 0; pixelY < 16; pixelY++) {
				float spriteU = minU + (pixelX + 0.5f) / 16 * (maxU - minU);
				float spriteV = minV + (pixelY + 0.5f) / 16 * (maxV - minV);
				pixels[pixelY * 16 + pixelX] = texelColor(sprite, spriteU, spriteV, quad.color(), quad.alpha());
			}
		}
		return new DhApiModelQuad(x, y, z, tileU, tileV, pixels, quad.cullSide());
	}

	/** Reads a texel and tints it */
	@SuppressWarnings("resource")
	private static int texelColor(TextureAtlasSprite sprite, float u, float v, int color, Quad.Alpha alpha) {
		// The atlas owns these, never close them
		int texelX = Math.clamp((int) (u * sprite.contents().width()), 0, sprite.contents().width() - 1);
		int texelY = Math.clamp((int) (v * sprite.contents().height()), 0, sprite.contents().height() - 1);
		// MC is ABGR, DH wants ARGB
		int abgr = sprite.contents().getOriginalImage().getPixelRGBA(texelX, texelY);
		int argb = FastColor.ARGB32.multiply(FastColor.ABGR32.fromArgb32(abgr), color);
		int opacity = FastColor.ARGB32.alpha(argb);
		return switch (alpha) {
			case OPAQUE -> FastColor.ARGB32.opaque(argb);
			case CUTOUT -> opacity < 26 ? 0 : FastColor.ARGB32.opaque(argb);
			case TRANSLUCENT -> argb;
			case LEGACY -> opacity < 26 ? 0 : argb;
		};
	}

	public static int[] spritePixels(TextureAtlasSprite sprite) {
		int[] pixels = new int[256];
		for (int v = 0; v < 16; v++) {
			for (int u = 0; u < 16; u++) {
				pixels[v * 16 + u] = texelColor(sprite, (u + 0.5f) / 16, (v + 0.5f) / 16, -1, Quad.Alpha.TRANSLUCENT);
			}
		}
		return pixels;
	}

	/** Approximates a coarse LOD face from the same model seen at block detail. */
	static int[] facePixels(List<Quad> quads, EDhApiDirection side, int fallbackColor) {
		record Projection(Quad quad, Vector3f[] corners, float depth) {}
		List<Projection> projections = new ArrayList<>();
		for (Quad quad : quads) {
			if (quad.normal().dot(side.x, side.y, side.z) <= 1e-6f) {
				continue;
			}
			Vector3f[] corners = new Vector3f[4];
			float depth = 0;
			for (int i = 0; i < 4; i++) {
				Vector3f p = quad.corners()[i];
				depth += p.dot(side.x, side.y, side.z);
				corners[i] = switch (side) {
					case UP -> new Vector3f(p.x, p.z, 0);
					case DOWN -> new Vector3f(p.x, 1 - p.z, 0);
					case NORTH -> new Vector3f(1 - p.x, 1 - p.y, 0);
					case SOUTH -> new Vector3f(p.x, 1 - p.y, 0);
					case WEST -> new Vector3f(p.z, 1 - p.y, 0);
					case EAST -> new Vector3f(1 - p.z, 1 - p.y, 0);
				};
			}
			projections.add(new Projection(quad, corners, depth));
		}
		int[] pixels = new int[256];
		if (projections.isEmpty()) {
			Arrays.fill(pixels, fallbackColor);
			return pixels;
		}
		projections.sort(Comparator.comparingDouble(Projection::depth));
		for (Projection projection : projections) {
			for (int[] triangle : TRIANGLES) {
				rasterize(projection.quad(), projection.corners(), triangle, pixels);
			}
		}
		return pixels;
	}

	private static void rasterize(Quad quad, Vector3f[] corners, int[] triangle, int[] pixels) {
		Vector3f a = corners[triangle[0]];
		Vector3f b = corners[triangle[1]];
		Vector3f c = corners[triangle[2]];
		float area = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
		if (Math.abs(area) < 1e-6f) {
			return;
		}
		int minX = Math.clamp((int) Math.floor(Math.min(a.x, Math.min(b.x, c.x)) * 16), 0, 16);
		int maxX = Math.clamp((int) Math.ceil(Math.max(a.x, Math.max(b.x, c.x)) * 16), 0, 16);
		int minY = Math.clamp((int) Math.floor(Math.min(a.y, Math.min(b.y, c.y)) * 16), 0, 16);
		int maxY = Math.clamp((int) Math.ceil(Math.max(a.y, Math.max(b.y, c.y)) * 16), 0, 16);
		for (int y = minY; y < maxY; y++) {
			for (int x = minX; x < maxX; x++) {
				float u = (x + 0.5f) / 16 - a.x;
				float v = (y + 0.5f) / 16 - a.y;
				float wb = (u * (c.y - a.y) - v * (c.x - a.x)) / area;
				float wc = ((b.x - a.x) * v - (b.y - a.y) * u) / area;
				float wa = 1 - wb - wc;
				// The second triangle shares the 0-2 edge. Blend pixels on that edge once.
				if (wa >= 0 && wb >= 0 && wc >= 0 && (triangle == TRIANGLES[0] || wb > 0)) {
					int pixel = y * 16 + x;
					pixels[pixel] = over(sample(quad, triangle, wa, wb, wc), pixels[pixel]);
				}
			}
		}
	}

	private static int over(int source, int dest) {
		int alpha = FastColor.ARGB32.alpha(source);
		if (alpha == 0) {
			return dest;
		}
		int background = FastColor.ARGB32.alpha(dest) * (255 - alpha) / 255;
		int total = alpha + background;
		return FastColor.ARGB32.color(total,
			(FastColor.ARGB32.red(source) * alpha + FastColor.ARGB32.red(dest) * background) / total,
			(FastColor.ARGB32.green(source) * alpha + FastColor.ARGB32.green(dest) * background) / total,
			(FastColor.ARGB32.blue(source) * alpha + FastColor.ARGB32.blue(dest) * background) / total);
	}

	/** Paints the tile from the original quads */
	private static int[] paintedPixels(Quad quad) {
		int[] pixels = new int[256];
		for (int pixelX = 0; pixelX < 16; pixelX++) {
			for (int pixelY = 0; pixelY < 16; pixelY++) {
				Vector3f point = pointOnTile(quad.corners(), (pixelX + 0.5f) / 16, (pixelY + 0.5f) / 16);
				Spot spot = closestSpot(quad.originals(), point);
				pixels[pixelY * 16 + pixelX] = spot == null ? 0 : colorAt(spot);
			}
		}
		return pixels;
	}

	/** Tile spot to quad spot, split the same way DH does */
	private static Vector3f pointOnTile(Vector3f[] corners, float tileU, float tileV) {
		if (tileV >= tileU) {
			return new Vector3f(corners[0])
				.add(new Vector3f(corners[1]).sub(corners[0]).mul(tileV))
				.add(new Vector3f(corners[2]).sub(corners[1]).mul(tileU));
		}
		return new Vector3f(corners[0])
			.add(new Vector3f(corners[3]).sub(corners[0]).mul(tileU))
			.add(new Vector3f(corners[2]).sub(corners[3]).mul(tileV));
	}

	/** Which original triangle the point is most inside */
	private static Spot closestSpot(List<Quad> originals, Vector3f point) {
		Spot closest = null;
		float furthestInside = -Float.MAX_VALUE;
		for (Quad original : originals) {
			for (int[] triangle : TRIANGLES) {
				float[] weights = weightsAt(original.corners(), triangle, point);
				if (weights == null) {
					continue;
				}
				float howFarInside = Math.min(weights[0], Math.min(weights[1], weights[2]));
				if (howFarInside > furthestInside) {
					furthestInside = howFarInside;
					closest = new Spot(original, triangle, weights);
				}
			}
		}
		return closest;
	}

	/** How much of each corner the point is */
	private static float[] weightsAt(Vector3f[] corners, int[] triangle, Vector3f point) {
		Vector3f first = corners[triangle[0]];
		Vector3f toSecond = new Vector3f(corners[triangle[1]]).sub(first);
		Vector3f toThird = new Vector3f(corners[triangle[2]]).sub(first);
		Vector3f normal = new Vector3f(toSecond).cross(toThird);
		float normalLengthSquared = normal.lengthSquared();
		if (normalLengthSquared < 1e-14f) {
			return null;
		}
		Vector3f toPoint = new Vector3f(point).sub(first);
		float secondWeight = new Vector3f(toPoint).cross(toThird).dot(normal) / normalLengthSquared;
		float thirdWeight = new Vector3f(toSecond).cross(toPoint).dot(normal) / normalLengthSquared;
		return new float[] {1 - secondWeight - thirdWeight, secondWeight, thirdWeight};
	}

	/** Texture color at that spot */
	private static int colorAt(Spot spot) {
		float a = Math.max(0, spot.weights()[0]);
		float b = Math.max(0, spot.weights()[1]);
		float c = Math.max(0, spot.weights()[2]);
		float total = a + b + c;
		return sample(spot.original(), spot.triangle(), a / total, b / total, c / total);
	}

	private static int sample(Quad quad, int[] triangle, float a, float b, float c) {
		Vector2f first = quad.uvs()[triangle[0]];
		Vector2f second = quad.uvs()[triangle[1]];
		Vector2f third = quad.uvs()[triangle[2]];
		int color = quad.color();
		if (quad.cornerColors() != null) {
			int[] colors = quad.cornerColors();
			int ab = (a + b == 0) ? colors[triangle[0]] : FastColor.ARGB32.lerp(b / (a + b), colors[triangle[0]], colors[triangle[1]]);
			color = FastColor.ARGB32.lerp(c, ab, colors[triangle[2]]);
		}
		return texelColor(quad.sprite(), a * first.x + b * second.x + c * third.x, a * first.y + b * second.y + c * third.y, color, quad.alpha());
	}
}
