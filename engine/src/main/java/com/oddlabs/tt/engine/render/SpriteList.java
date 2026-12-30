package com.oddlabs.tt.engine.render;

import com.oddlabs.geometry.AnimationInfo;
import com.oddlabs.geometry.SkeletonData;
import com.oddlabs.geometry.SpriteInfo;
import com.oddlabs.geometry.gltf.GltfAsset;
import com.oddlabs.geometry.gltf.GltfLoader;
import com.oddlabs.geometry.gltf.GltfMaterialSpec;
import com.oddlabs.geometry.gltf.GltfSceneGraph;
import com.oddlabs.tt.base.geom.FixedBounds;
import com.oddlabs.tt.engine.resource.GeometryFormat;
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
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;

/// Manages a collection of 3D sprites and their associated shared OpenGL resources, including index buffers, vertex
/// attributes, skeletal VBOs, and native glTF 2.0 scene-graph or legacy `.binsprite` evaluation.
public final class SpriteList implements AutoCloseable {
  private static final SpriteList QUAD_INSTANCE = new SpriteList(new float[] {0, 0, 1, 0, 1, 1, 0, 1});

  private final List<FixedBounds> bounds;
  private final Sprite sprite;
  private final String[] animation_names;
  private final Map<String, Integer> animation_index_by_name;

  private final @Nullable GltfSceneGraph gltf_scene_graph;
  private final GltfSceneGraph.@Nullable Scratch gltf_scratch;

  // Legacy .binsprite fallback state (always null for glTF 2.0 assets)
  private final AnimationInfo.AnimationType @Nullable [] type_array;
  private final AnimationInfo @Nullable [] animation_infos;
  private final @Nullable SkeletonData skeleton_data;
  private final Matrix4fc @Nullable [] initial_pose_matrices;
  private final float @Nullable [] cpw_array;
  private final int @Nullable [] animation_length_array;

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

  /// Pure-Java legacy `.binsprite` frame-index and 3x4 bone-matrix tween evaluator isolated from `SpriteList.<clinit>`.
  static final class LegacyTweenEvaluator {
    static final int FLOATS_PER_BONE_MATRIX = 12;

    private LegacyTweenEvaluator() {}

    static int resolveFrameIndex(int rawFrame, int length, AnimationInfo.AnimationType type) {
      return type == AnimationInfo.AnimationType.LOOP ? (rawFrame % length) : Math.min(rawFrame, length - 1);
    }

    static void interpolateBoneMatrix(
        float[] frame1Data, float[] frame2Data, int boneIndex, float tween, Matrix4f dest) {
      int offset = boneIndex * FLOATS_PER_BONE_MATRIX;
      float t0 = 1.0f - tween;
      dest.set(
          frame1Data[offset] * t0 + frame2Data[offset] * tween,
          frame1Data[offset + 4] * t0 + frame2Data[offset + 4] * tween,
          frame1Data[offset + 8] * t0 + frame2Data[offset + 8] * tween,
          0.0f,
          frame1Data[offset + 1] * t0 + frame2Data[offset + 1] * tween,
          frame1Data[offset + 5] * t0 + frame2Data[offset + 5] * tween,
          frame1Data[offset + 9] * t0 + frame2Data[offset + 9] * tween,
          0.0f,
          frame1Data[offset + 2] * t0 + frame2Data[offset + 2] * tween,
          frame1Data[offset + 6] * t0 + frame2Data[offset + 6] * tween,
          frame1Data[offset + 10] * t0 + frame2Data[offset + 10] * tween,
          0.0f,
          frame1Data[offset + 3] * t0 + frame2Data[offset + 3] * tween,
          frame1Data[offset + 7] * t0 + frame2Data[offset + 7] * tween,
          frame1Data[offset + 11] * t0 + frame2Data[offset + 11] * tween,
          1.0f);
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
    this.type_array = null;
    this.animation_infos = null;
    this.skeleton_data = null;
    this.initial_pose_matrices = null;
    this.cpw_array = null;
    this.animation_length_array = null;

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

    this.sprite =
        new Sprite(
            new String[0][0], vertices.length / 3, indices.length / 3, null, false, lighted, culled, false, false, 0);
  }

  private SpriteList(float[] quad_texcoords) {
    this.bounds = List.of(FixedBounds.EMPTY);
    this.animation_names = new String[] {"default"};
    this.animation_index_by_name = buildAnimationNameMap(this.animation_names);
    this.gltf_scene_graph = null;
    this.gltf_scratch = null;
    this.type_array = new AnimationInfo.AnimationType[] {AnimationInfo.AnimationType.LOOP};
    this.animation_infos = null;
    this.skeleton_data = null;
    this.initial_pose_matrices = null;
    this.cpw_array = null;
    this.animation_length_array = null;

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
    short[] rawIndices;
    float[] rawVertices;
    float[] rawNormals;
    float[] rawTexCoords;
    float @Nullable [] clearColor;
    ByteBuffer all_bone_indices;
    FloatBuffer all_bone_weights;
    GltfMaterialSpec @Nullable [] gltfMaterials;
    String @Nullable [][] legacyTextures;

    if (sprite_file.getFormat() == GeometryFormat.GLB) {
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
      this.type_array = null;
      this.animation_infos = null;
      this.skeleton_data = null;
      this.initial_pose_matrices = null;
      this.cpw_array = null;
      this.animation_length_array = null;

      rawIndices = asset.indices();
      rawVertices = asset.vertices();
      rawNormals = asset.normals();
      rawTexCoords = asset.texCoords();
      clearColor = null;
      gltfMaterials = asset.materials();
      legacyTextures = null;

      byte[] glbBoneIndices = asset.boneIndices();
      float[] glbBoneWeights = asset.boneWeights();
      if (asset.isSkeletal() && glbBoneIndices != null && glbBoneWeights != null) {
        all_bone_indices = BufferUtils.createByteBuffer(glbBoneIndices.length).put(glbBoneIndices);
        all_bone_weights = BufferUtils.createFloatBuffer(glbBoneWeights.length).put(glbBoneWeights);
      } else {
        all_bone_indices = null;
        all_bone_weights = null;
      }
    } else {
      SpriteFile.LegacyBinSprite legacy = sprite_file.readLegacyBinSprite();
      SpriteInfo info = legacy.spriteInfo();
      AnimationInfo[] animInfos = legacy.animations();
      SkeletonData skelData = legacy.skeleton();

      this.gltf_scene_graph = null;
      this.gltf_scratch = null;
      this.animation_infos = animInfos;
      this.skeleton_data = skelData;

      if (skelData != null) {
        String[] boneNames = skelData.boneNames();
        this.initial_pose_matrices = new Matrix4fc[boneNames.length];
        for (int i = 0; i < boneNames.length; i++) {
          float[] ipd = skelData.getInitialPose(i);
          if (ipd != null) {
            this.initial_pose_matrices[i] = new Matrix4f().set(ipd);
          }
        }
      } else {
        this.initial_pose_matrices = null;
      }

      this.cpw_array = new float[animInfos.length];
      this.type_array = new AnimationInfo.AnimationType[animInfos.length];
      this.animation_names = new String[animInfos.length];
      this.animation_length_array = new int[animInfos.length];
      for (int i = 0; i < animInfos.length; i++) {
        this.cpw_array[i] = 1f / animInfos[i].getWPC();
        this.type_array[i] = animInfos[i].getType();
        this.animation_names[i] = animInfos[i].getName();
        this.animation_length_array[i] = animInfos[i].getFrames().length;
      }
      this.animation_index_by_name = buildAnimationNameMap(this.animation_names);

      rawIndices = info.getIndices();
      rawVertices = info.getVertices();
      rawNormals = info.getNormals();
      rawTexCoords = info.getTexCoords();
      clearColor = info.getClearColor();
      gltfMaterials = null;
      legacyTextures = info.getTextures();

      int totalVertices = rawTexCoords.length / 2;
      if (skelData != null) {
        byte[] flatIndices = SpriteFile.flattenBoneIndices(info.getSkinNames(), totalVertices);
        float[] flatWeights = SpriteFile.flattenBoneWeights(info.getSkinWeights(), totalVertices);
        all_bone_indices = BufferUtils.createByteBuffer(flatIndices.length).put(flatIndices);
        all_bone_weights = BufferUtils.createFloatBuffer(flatWeights.length).put(flatWeights);
      } else {
        all_bone_indices = null;
        all_bone_weights = null;
      }
    }

    this.bounds = List.of(sprite_file.getModelBounds().defaultBounds());

    int total_indices = rawIndices.length;
    int total_vertices = rawTexCoords.length / 2;

    ShortBuffer all_indices = BufferUtils.createShortBuffer(total_indices).put(rawIndices);
    FloatBuffer all_positions = BufferUtils.createFloatBuffer(total_vertices * 3).put(rawVertices);
    FloatBuffer all_normals = BufferUtils.createFloatBuffer(total_vertices * 3).put(rawNormals);
    FloatBuffer all_texcoords = BufferUtils.createFloatBuffer(total_vertices * 2).put(rawTexCoords);

    if (gltfMaterials != null) {
      this.sprite =
          new Sprite(
              gltfMaterials,
              total_vertices,
              total_indices / 3,
              clearColor,
              sprite_file.isLighted(),
              sprite_file.hasModulateColor(),
              sprite_file.hasMaxAlpha(),
              sprite_file.getMipmapCutoff());
    } else {
      this.sprite =
          new Sprite(
              legacyTextures,
              total_vertices,
              total_indices / 3,
              clearColor,
              sprite_file.hasAlpha(),
              sprite_file.isLighted(),
              sprite_file.isCulled(),
              sprite_file.hasModulateColor(),
              sprite_file.hasMaxAlpha(),
              sprite_file.getMipmapCutoff());
    }

    all_indices.flip();
    indices = new ShortVBO(GL15.GL_STATIC_DRAW, all_indices);

    all_positions.flip();
    positions = new FloatVBO(GL15.GL_STATIC_DRAW, all_positions);

    all_normals.flip();
    normals = new FloatVBO(GL15.GL_STATIC_DRAW, all_normals);

    all_texcoords.flip();
    texcoords = new FloatVBO(GL15.GL_STATIC_DRAW, all_texcoords);

    if (all_bone_indices != null && all_bone_weights != null) {
      all_bone_indices.flip();
      bone_indices = new ByteVBO(GL15.GL_STATIC_DRAW, all_bone_indices);

      all_bone_weights.flip();
      bone_weights = new FloatVBO(GL15.GL_STATIC_DRAW, all_bone_weights);
    } else {
      bone_indices = null;
      bone_weights = null;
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
    if (gltf_scene_graph != null) {
      return gltf_scene_graph.isSkinned() && bone_indices != null && bone_weights != null;
    }
    return skeleton_data != null && getBoneCount() > 0;
  }

  public boolean hasSocket(String socketName) {
    if (gltf_scene_graph != null) {
      return gltf_scene_graph.hasNode(socketName);
    }
    return skeleton_data != null && skeleton_data.hasBone(socketName);
  }

  public int getBoneCount() {
    if (gltf_scene_graph != null) {
      return gltf_scene_graph.jointCount();
    }
    return skeleton_data != null ? skeleton_data.boneNames().length : 0;
  }

  /// Returns the scene-graph node index (glTF) or bone index (legacy `.binsprite`) for `socketName`, or `-1` if absent.
  public int getSocketIndex(String socketName) {
    if (gltf_scene_graph != null) {
      return gltf_scene_graph.findNodeIndex(socketName);
    }
    return skeleton_data != null ? skeleton_data.findBoneIndex(socketName) : -1;
  }

  private boolean isValidLegacyAnimation(int animationIndex) {
    return initial_pose_matrices != null
        && animation_infos != null
        && type_array != null
        && cpw_array != null
        && animation_length_array != null
        && animationIndex >= 0
        && animationIndex < animation_infos.length;
  }

  /// Evaluates bone skinning matrices into `dest` for the given animation and ticks, returning `false` if unavailable.
  ///
  /// Render-thread confined: mutates this `SpriteList`'s internal glTF scratch buffers.
  public boolean evaluateSkeleton(int animationIndex, float animTicks, Matrix4f[] dest) {
    if (gltf_scene_graph != null && gltf_scratch != null) {
      return gltf_scene_graph.evaluateJoints(animationIndex, animTicks, gltf_scratch, dest);
    }
    if (!isValidLegacyAnimation(animationIndex)) {
      return false;
    }

    AnimationInfo animInfo = animation_infos[animationIndex];
    float animPosition = animTicks * cpw_array[animationIndex];
    int len = animation_length_array[animationIndex];
    float exactFrame = animPosition * len;

    int rawFrame = (int) exactFrame;
    float tween = exactFrame - rawFrame;
    AnimationInfo.AnimationType type = type_array[animationIndex];
    int frame1 = LegacyTweenEvaluator.resolveFrameIndex(rawFrame, len, type);
    int frame2 = LegacyTweenEvaluator.resolveFrameIndex(rawFrame + 1, len, type);

    float[] frame1Data = animInfo.getFrames()[frame1];
    float[] frame2Data = animInfo.getFrames()[frame2];
    int numBones = Math.min(dest.length, initial_pose_matrices.length);

    for (int bone = 0; bone < numBones; bone++) {
      LegacyTweenEvaluator.interpolateBoneMatrix(frame1Data, frame2Data, bone, tween, dest[bone]);
    }
    return true;
  }

  /// Evaluates and writes the sprite-model-space transform for `socketName` into `dest`.
  public boolean getSocketTransform(String socketName, int animationIndex, float animTicks, Matrix4f dest) {
    int socketIndex = getSocketIndex(socketName);
    return socketIndex >= 0 && getSocketTransform(socketIndex, animationIndex, animTicks, dest);
  }

  /// Evaluates and writes the sprite-model-space transform for `socketOrBoneIndex` into `dest`.
  ///
  /// Render-thread confined: mutates this `SpriteList`'s internal glTF scratch buffers.
  public boolean getSocketTransform(int socketOrBoneIndex, int animationIndex, float animTicks, Matrix4f dest) {
    if (gltf_scene_graph != null && gltf_scratch != null) {
      return gltf_scene_graph.evaluateNodeWorld(socketOrBoneIndex, animationIndex, animTicks, gltf_scratch, dest);
    }
    if (!isValidLegacyAnimation(animationIndex)
        || socketOrBoneIndex < 0
        || socketOrBoneIndex >= initial_pose_matrices.length) {
      return false;
    }
    Matrix4fc initPose = initial_pose_matrices[socketOrBoneIndex];
    if (initPose == null) {
      return false;
    }

    AnimationInfo animInfo = animation_infos[animationIndex];
    float animPosition = animTicks * cpw_array[animationIndex];
    int len = animation_length_array[animationIndex];
    float exactFrame = animPosition * len;

    int rawFrame = (int) exactFrame;
    float tween = exactFrame - rawFrame;
    AnimationInfo.AnimationType type = type_array[animationIndex];
    int frame1 = LegacyTweenEvaluator.resolveFrameIndex(rawFrame, len, type);
    int frame2 = LegacyTweenEvaluator.resolveFrameIndex(rawFrame + 1, len, type);

    float[] frame1Data = animInfo.getFrames()[frame1];
    float[] frame2Data = animInfo.getFrames()[frame2];
    LegacyTweenEvaluator.interpolateBoneMatrix(frame1Data, frame2Data, socketOrBoneIndex, tween, dest);
    dest.mul(initPose);
    return true;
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
