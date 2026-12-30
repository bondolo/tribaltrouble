package com.oddlabs.tt.engine.render;

import com.oddlabs.geometry.gltf.GltfAsset;
import com.oddlabs.geometry.gltf.GltfLoader;
import com.oddlabs.geometry.gltf.GltfSceneGraph;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.engine.resource.SpriteFile;
import com.oddlabs.tt.engine.vbo.ByteVBO;
import com.oddlabs.tt.engine.vbo.FloatVBO;
import com.oddlabs.tt.engine.vbo.ShortVBO;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;

/// Manages a 3D glTF 2.0 sprite and its shared OpenGL buffers, materials, and scene-graph animation evaluation.
public final class SpriteList implements AutoCloseable {
  private static final SpriteList QUAD_INSTANCE = new SpriteList(new float[] {0, 0, 1, 0, 1, 1, 0, 1});

  private final List<FixedBounds> bounds;
  private final Sprite sprite;
  private final String[] animation_names;
  private final Map<String, Integer> animation_index_by_name;

  private final @Nullable GltfSceneGraph gltf_scene_graph;
  private final GltfSceneGraph.@Nullable Scratch gltf_scratch;

  private final ShortVBO indices;
  private final FloatVBO positions;
  private final FloatVBO normals;
  private final FloatVBO texcoords;
  private final @Nullable ByteVBO bone_indices;
  private final @Nullable FloatVBO bone_weights;

  public static SpriteList getQuadInstance() {
    return QUAD_INSTANCE;
  }

  public static SpriteList createQuadInstance(float u1, float v1, float u2, float v2) {
    return new SpriteList(new float[] {u1, v1, u2, v1, u2, v2, u1, v2});
  }

  /// Creates an unskinned static mesh [SpriteList] with externally supplied material textures.
  ///
  /// @throws IllegalArgumentException if array lengths are empty, inconsistent with vertex count, or contain an
  ///   out-of-range vertex index
  public static SpriteList createStaticMesh(
      float[] vertices,
      float[] normals,
      float[] texcoords,
      short[] indices,
      FixedBounds bounds,
      boolean lighted,
      boolean culled) {
    StaticMeshValidator.validate(vertices, normals, texcoords, indices);
    return new SpriteList(vertices, normals, texcoords, indices, bounds, lighted, culled);
  }

  /// Pure-Java static mesh validator isolated from `SpriteList.<clinit>` so unit tests run without a GL context.
  static final class StaticMeshValidator {
    private StaticMeshValidator() {}

    static void validate(float[] vertices, float[] normals, float[] texcoords, short[] indices) {
      if (vertices.length == 0 || vertices.length % 3 != 0) {
        throw new IllegalArgumentException("vertices length must be a positive multiple of 3, got: " + vertices.length);
      }
      int vertCount = vertices.length / 3;
      if (normals.length != vertCount * 3) {
        throw new IllegalArgumentException(
            "normals length must be " + (vertCount * 3) + " for " + vertCount + " vertices, got: " + normals.length);
      }
      if (texcoords.length != vertCount * 2) {
        throw new IllegalArgumentException(
            "texcoords length must be "
                + (vertCount * 2)
                + " for "
                + vertCount
                + " vertices, got: "
                + texcoords.length);
      }
      if (indices.length == 0 || indices.length % 3 != 0) {
        throw new IllegalArgumentException("indices length must be a positive multiple of 3, got: " + indices.length);
      }
      for (int i = 0; i < indices.length; i++) {
        int idx = Short.toUnsignedInt(indices[i]);
        if (idx >= vertCount) {
          throw new IllegalArgumentException(
              "indices[" + i + "] = " + idx + " is out of range for " + vertCount + " vertices");
        }
      }
    }
  }

  private static Map<String, Integer> buildAnimationNameMap(String[] names) {
    if (names.length == 0) {
      return Map.of();
    }
    Map<String, Integer> map = new HashMap<>(names.length);
    for (int i = 0; i < names.length; i++) {
      map.putIfAbsent(names[i].toLowerCase(Locale.ROOT), i);
    }
    return Collections.unmodifiableMap(map);
  }

  private SpriteList(
      float[] vertices,
      float[] normals,
      float[] texcoords,
      short[] indices,
      FixedBounds bounds,
      boolean lighted,
      boolean culled) {
    this.bounds = List.of(bounds);
    this.animation_names = new String[0];
    this.animation_index_by_name = Map.of();
    this.gltf_scene_graph = null;
    this.gltf_scratch = null;

    FloatBuffer posBuf = BufferUtils.createFloatBuffer(vertices.length).put(vertices);
    posBuf.flip();
    this.positions = new FloatVBO(GL15.GL_STATIC_DRAW, posBuf);

    FloatBuffer normBuf = BufferUtils.createFloatBuffer(normals.length).put(normals);
    normBuf.flip();
    this.normals = new FloatVBO(GL15.GL_STATIC_DRAW, normBuf);

    FloatBuffer texCoordBuf = BufferUtils.createFloatBuffer(texcoords.length).put(texcoords);
    texCoordBuf.flip();
    this.texcoords = new FloatVBO(GL15.GL_STATIC_DRAW, texCoordBuf);

    ShortBuffer indexBuf = BufferUtils.createShortBuffer(indices.length).put(indices);
    indexBuf.flip();
    this.indices = new ShortVBO(GL15.GL_STATIC_DRAW, indexBuf);

    this.bone_indices = null;
    this.bone_weights = null;

    this.sprite = new Sprite(vertices.length / 3, indices.length / 3, lighted, culled);
  }

  private SpriteList(float[] quad_texcoords) {
    this.bounds = List.of(FixedBounds.EMPTY);
    this.animation_names = new String[] {"default"};
    this.animation_index_by_name = buildAnimationNameMap(this.animation_names);
    this.gltf_scene_graph = null;
    this.gltf_scratch = null;

    float[] quad_vertices = {
      -0.5f, -0.5f, 0f,
      0.5f, -0.5f, 0f,
      0.5f, 0.5f, 0f,
      -0.5f, 0.5f, 0f
    };
    float[] quad_normals = {0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1};
    short[] quad_indices = {0, 1, 2, 0, 2, 3};

    FloatBuffer posBuf = BufferUtils.createFloatBuffer(quad_vertices.length).put(quad_vertices);
    posBuf.flip();
    this.positions = new FloatVBO(GL15.GL_STATIC_DRAW, posBuf);

    FloatBuffer normBuf = BufferUtils.createFloatBuffer(quad_normals.length).put(quad_normals);
    normBuf.flip();
    this.normals = new FloatVBO(GL15.GL_STATIC_DRAW, normBuf);

    FloatBuffer texCoordBuf = BufferUtils.createFloatBuffer(quad_texcoords.length).put(quad_texcoords);
    texCoordBuf.flip();
    this.texcoords = new FloatVBO(GL15.GL_STATIC_DRAW, texCoordBuf);

    ShortBuffer indexBuf = BufferUtils.createShortBuffer(quad_indices.length).put(quad_indices);
    indexBuf.flip();
    this.indices = new ShortVBO(GL15.GL_STATIC_DRAW, indexBuf);

    this.bone_indices = null;
    this.bone_weights = null;

    this.sprite = new Sprite(4, 2, true);
  }

  public SpriteList(SpriteFile sprite_file) {
    GltfAsset asset;
    try (InputStream in = sprite_file.getURL().openStream()) {
      asset = GltfLoader.read(in, sprite_file.getLocation());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }

    GltfSceneGraph sceneGraph = asset.sceneGraph();
    this.gltf_scene_graph = sceneGraph;
    this.gltf_scratch = sceneGraph.createScratch();
    this.animation_names = sceneGraph.clipNames();
    this.animation_index_by_name = buildAnimationNameMap(this.animation_names);
    this.bounds = List.of(sprite_file.getModelBounds().defaultBounds());

    short[] rawIndices = asset.indices();
    float[] rawVertices = asset.vertices();
    float[] rawNormals = asset.normals();
    float[] rawTexCoords = asset.texCoords();
    int total_indices = rawIndices.length;
    int total_vertices = rawTexCoords.length / 2;

    this.sprite =
        new Sprite(
            asset.materials(),
            total_vertices,
            total_indices / 3,
            sprite_file.isLighted(),
            sprite_file.hasModulateColor(),
            sprite_file.hasMaxAlpha(),
            sprite_file.getMipmapCutoff());

    ShortBuffer all_indices = BufferUtils.createShortBuffer(total_indices).put(rawIndices);
    all_indices.flip();
    this.indices = new ShortVBO(GL15.GL_STATIC_DRAW, all_indices);

    FloatBuffer all_positions = BufferUtils.createFloatBuffer(total_vertices * 3).put(rawVertices);
    all_positions.flip();
    this.positions = new FloatVBO(GL15.GL_STATIC_DRAW, all_positions);

    FloatBuffer all_normals = BufferUtils.createFloatBuffer(total_vertices * 3).put(rawNormals);
    all_normals.flip();
    this.normals = new FloatVBO(GL15.GL_STATIC_DRAW, all_normals);

    FloatBuffer all_texcoords = BufferUtils.createFloatBuffer(total_vertices * 2).put(rawTexCoords);
    all_texcoords.flip();
    this.texcoords = new FloatVBO(GL15.GL_STATIC_DRAW, all_texcoords);

    byte[] glbBoneIndices = asset.boneIndices();
    float[] glbBoneWeights = asset.boneWeights();
    if (asset.isSkeletal() && glbBoneIndices != null && glbBoneWeights != null) {
      ByteBuffer all_bone_indices = BufferUtils.createByteBuffer(glbBoneIndices.length).put(glbBoneIndices);
      all_bone_indices.flip();
      this.bone_indices = new ByteVBO(GL15.GL_STATIC_DRAW, all_bone_indices);

      FloatBuffer all_bone_weights = BufferUtils.createFloatBuffer(glbBoneWeights.length).put(glbBoneWeights);
      all_bone_weights.flip();
      this.bone_weights = new FloatVBO(GL15.GL_STATIC_DRAW, all_bone_weights);
    } else {
      this.bone_indices = null;
      this.bone_weights = null;
    }
  }

  public List<FixedBounds> getBounds() {
    return bounds;
  }

  public Sprite getSprite() {
    return sprite;
  }

  public String[] getAnimationNames() {
    return animation_names;
  }

  public int getAnimationIndex(String name) {
    Integer found = animation_index_by_name.get(name.toLowerCase(Locale.ROOT));
    return found != null ? found : -1;
  }

  /// Resolves an animation clip index by semantic `animationName` (case-insensitive), falling back to a clamped
  /// `fallbackIndex` when `animationName` is null or absent.
  public int resolveAnimationIndex(@Nullable String animationName, int fallbackIndex) {
    if (animation_names.length == 0) {
      return 0;
    }
    if (animationName != null) {
      Integer found = animation_index_by_name.get(animationName.toLowerCase(Locale.ROOT));
      if (found != null) {
        return found;
      }
    }
    return Math.clamp(fallbackIndex, 0, animation_names.length - 1);
  }

  public ShortVBO getIndices() {
    return indices;
  }

  public FloatVBO getPositions() {
    return positions;
  }

  public FloatVBO getNormals() {
    return normals;
  }

  public FloatVBO getTexcoords() {
    return texcoords;
  }

  public @Nullable ByteVBO getBoneIndices() {
    return bone_indices;
  }

  public @Nullable FloatVBO getBoneWeights() {
    return bone_weights;
  }

  public boolean isSkeletal() {
    return gltf_scene_graph != null && gltf_scene_graph.isSkinned() && bone_indices != null && bone_weights != null;
  }

  public boolean hasSocket(String socketName) {
    return gltf_scene_graph != null && gltf_scene_graph.hasNode(socketName);
  }

  public int getBoneCount() {
    return gltf_scene_graph != null ? gltf_scene_graph.jointCount() : 0;
  }

  /// Returns the glTF scene-graph node index for `socketName`, or `-1` if absent.
  public int getSocketIndex(String socketName) {
    return gltf_scene_graph != null ? gltf_scene_graph.findNodeIndex(socketName) : -1;
  }

  /// Evaluates bone skinning matrices into `dest` for the given animation and ticks, returning `false` if unavailable.
  ///
  /// Render-thread confined: mutates this `SpriteList`'s internal glTF scratch buffers.
  public boolean evaluateSkeleton(int animationIndex, float animTicks, Matrix4f[] dest) {
    return gltf_scene_graph != null
        && gltf_scratch != null
        && gltf_scene_graph.evaluateJoints(animationIndex, animTicks, gltf_scratch, dest);
  }

  /// Evaluates and writes the sprite-model-space transform for `socketName` into `dest`.
  public boolean getSocketTransform(String socketName, int animationIndex, float animTicks, Matrix4f dest) {
    int socketIndex = getSocketIndex(socketName);
    return socketIndex >= 0 && getSocketTransform(socketIndex, animationIndex, animTicks, dest);
  }

  /// Evaluates and writes the sprite-model-space transform for `socketNodeIndex` into `dest`.
  ///
  /// Render-thread confined: mutates this `SpriteList`'s internal glTF scratch buffers.
  public boolean getSocketTransform(int socketNodeIndex, int animationIndex, float animTicks, Matrix4f dest) {
    return gltf_scene_graph != null
        && gltf_scratch != null
        && gltf_scene_graph.evaluateNodeWorld(socketNodeIndex, animationIndex, animTicks, gltf_scratch, dest);
  }

  @Override
  public void close() {
    indices.close();
    positions.close();
    normals.close();
    texcoords.close();
    if (bone_indices != null) {
      bone_indices.close();
    }
    if (bone_weights != null) {
      bone_weights.close();
    }
  }
}
