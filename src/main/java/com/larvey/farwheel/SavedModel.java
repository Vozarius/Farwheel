package com.larvey.farwheel;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiDirection;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector2f;
import org.joml.Vector3f;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** Versioned payload in DH's existing block-state palette. Sprite names and local UVs survive atlas rebuilds. */
final class SavedModel {
	static final String MARKER = "|farwheel:1|";
	// DH writes the whole block+biome entry with DataOutputStream.writeUTF.
	static final int MAX_PAYLOAD_LENGTH = 32_000;
	static final int MAX_QUADS = 512;
	private static final int MAX_RESOURCE_LENGTH = 512;
	private static final EDhApiDirection[] SIDES = EDhApiDirection.values();
	private static final Quad.Alpha[] ALPHA_MODES = Quad.Alpha.values();

	record Surface(ResourceLocation atlas, ResourceLocation sprite, Vector3f[] corners, Vector2f[] uvs, int color,
				   EDhApiDirection cull, Quad.Alpha alpha, int[] cornerColors) {
		static Surface of(Quad quad) {
			return new Surface(quad.sprite().atlasLocation(), quad.sprite().contents().name(), quad.corners(), quad.uvs(),
				quad.color(), quad.cullSide(), quad.alpha(), quad.cornerColors());
		}

		Quad withSprite(TextureAtlasSprite texture) {
			return new Quad(corners, uvs, texture, color, cull, List.of(), alpha, cornerColors);
		}

		@Override
		public boolean equals(Object obj) {
			return this == obj || obj instanceof Surface other && color == other.color && cull == other.cull && alpha == other.alpha
				&& atlas.equals(other.atlas) && sprite.equals(other.sprite) && Arrays.equals(corners, other.corners)
				&& Arrays.equals(uvs, other.uvs) && Arrays.equals(cornerColors, other.cornerColors);
		}

		@Override
		public int hashCode() {
			int hash = 31 * atlas.hashCode() + sprite.hashCode();
			hash = 31 * hash + color;
			hash = 31 * hash + (cull == null ? 0 : cull.ordinal() + 1);
			hash = 31 * hash + alpha.ordinal();
			hash = 31 * hash + Arrays.hashCode(corners);
			hash = 31 * hash + Arrays.hashCode(uvs);
			return 31 * hash + Arrays.hashCode(cornerColors);
		}
	}

	static String encode(List<Surface> surfaces) throws IOException {
		if (surfaces.isEmpty() || surfaces.size() > MAX_QUADS) {
			throw new IOException("Model quad count outside the palette limit: " + surfaces.size());
		}
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(bytes))) {
			out.writeShort(surfaces.size());
			for (Surface surface : surfaces) {
				writeResource(out, surface.atlas());
				writeResource(out, surface.sprite());
				out.writeByte(surface.cull() == null ? -1 : surface.cull().ordinal());
				out.writeByte(surface.alpha().ordinal());
				out.writeInt(surface.color());
				out.writeBoolean(surface.cornerColors() != null);
				for (int i = 0; i < 4; i++) {
					Vector3f p = surface.corners()[i];
					Vector2f uv = surface.uvs()[i];
					out.writeFloat(finite(p.x));
					out.writeFloat(finite(p.y));
					out.writeFloat(finite(p.z));
					out.writeFloat(finite(uv.x));
					out.writeFloat(finite(uv.y));
					if (surface.cornerColors() != null) {
						out.writeInt(surface.cornerColors()[i]);
					}
				}
			}
		}
		String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
		if (payload.length() > MAX_PAYLOAD_LENGTH) {
			throw new IOException("Model exceeds the palette entry size limit");
		}
		return payload;
	}

	static List<Surface> decode(String payload) throws IOException {
		if (payload.isEmpty() || payload.length() > MAX_PAYLOAD_LENGTH) {
			throw new IOException("Invalid model palette entry size");
		}
		try (DataInputStream in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(payload))))) {
			int count = in.readUnsignedShort();
			if (count < 1 || count > MAX_QUADS) {
				throw new IOException("Invalid model quad count: " + count);
			}
			List<Surface> surfaces = new ArrayList<>(count);
			for (int quad = 0; quad < count; quad++) {
				ResourceLocation atlas = readResource(in);
				ResourceLocation sprite = readResource(in);
				int cull = in.readByte();
				int alpha = in.readUnsignedByte();
				if (cull < -1 || cull >= SIDES.length || alpha >= ALPHA_MODES.length) {
					throw new IOException("Invalid face direction or render layer");
				}
				int color = in.readInt();
				int[] cornerColors = in.readBoolean() ? new int[4] : null;
				Vector3f[] corners = new Vector3f[4];
				Vector2f[] uvs = new Vector2f[4];
				for (int i = 0; i < 4; i++) {
					corners[i] = new Vector3f(finite(in.readFloat()), finite(in.readFloat()), finite(in.readFloat()));
					uvs[i] = new Vector2f(finite(in.readFloat()), finite(in.readFloat()));
					if (cornerColors != null) {
						cornerColors[i] = in.readInt();
					}
				}
				surfaces.add(new Surface(atlas, sprite, corners, uvs, color, cull == -1 ? null : SIDES[cull], ALPHA_MODES[alpha], cornerColors));
			}
			if (in.read() != -1) {
				throw new IOException("Unexpected trailing model data");
			}
			return surfaces;
		} catch (IllegalArgumentException error) {
			throw new IOException("Invalid model palette entry", error);
		}
	}

	private static void writeResource(DataOutputStream out, ResourceLocation id) throws IOException {
		String value = id.toString();
		if (value.length() > MAX_RESOURCE_LENGTH) {
			throw new IOException("Model resource identifier outside the palette limit");
		}
		out.writeUTF(value);
	}

	private static ResourceLocation readResource(DataInputStream in) throws IOException {
		int length = in.readUnsignedShort();
		if (length > MAX_RESOURCE_LENGTH) {
			throw new IOException("Model resource identifier outside the palette limit");
		}
		ResourceLocation resource = ResourceLocation.tryParse(new String(in.readNBytes(length), java.nio.charset.StandardCharsets.US_ASCII));
		if (resource == null) {
			throw new IOException("Invalid model resource identifier");
		}
		return resource;
	}

	private static float finite(float value) throws IOException {
		if (!Float.isFinite(value)) {
			throw new IOException("Non-finite model coordinate");
		}
		return value == 0 ? 0 : value;
	}
}
