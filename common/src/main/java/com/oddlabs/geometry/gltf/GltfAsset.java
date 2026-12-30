package com.oddlabs.geometry.gltf;

import com.oddlabs.geometry.manifest.GeometryBoundsManifest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/// Validated Z-up Tribal Trouble mesh, material-variant, and native glTF 2.0 scene-graph asset.
public record GltfAsset(
    short[] indices,
    float[] vertices,
    float[] normals,
    float[] tangents,
    float[] texCoords,
    GltfMaterialSpec[] materials,
    byte @Nullable [] boneIndices,
    float @Nullable [] boneWeights,
    GltfSceneGraph sceneGraph) {

  private static final int BONES_PER_VERTEX = 4;

  public int vertexCount() {
    return vertices.length / 3;
  }

  public int triangleCount() {
    return indices.length / 3;
  }

  public boolean isSkeletal() {
    return sceneGraph.isSkinned() && boneIndices != null && boneWeights != null;
  }

  /// Computes the format-independent `ModelBoundsEntry` (`defaultBounds` plus optional name-keyed `animations` map).
  public GeometryBoundsManifest.ModelBoundsEntry computeModelBoundsEntry() {
    if (!isSkeletal() || sceneGraph.clipCount() == 0) {
      GeometryBoundsManifest.AxisBounds staticBounds = computeStaticVertexBounds();
      return new GeometryBoundsManifest.ModelBoundsEntry(staticBounds.min(), staticBounds.max(), Map.of());
    }

    Map<String, GeometryBoundsManifest.AnimationBoundsEntry> animEntries = new TreeMap<>();
    GltfSceneGraph.Scratch scratch = sceneGraph.createScratch();
    Matrix4f[] jointMatrices = new Matrix4f[sceneGraph.jointCount()];
    for (int j = 0; j < jointMatrices.length; j++) {
      jointMatrices[j] = new Matrix4f();
    }

    GeometryBoundsManifest.AxisBounds defaultBounds = null;
    int idleIdx = sceneGraph.findClipIndex("idle");
    int defaultClipIdx = idleIdx >= 0 ? idleIdx : 0;

    for (int c = 0; c < sceneGraph.clipCount(); c++) {
      GltfSceneGraph.AnimationClip clip = sceneGraph.clip(c);
      GeometryBoundsManifest.AxisBounds clipBounds = computeClipBounds(c, clip, scratch, jointMatrices);
      if (c == defaultClipIdx) {
        defaultBounds = clipBounds;
      }
      GeometryBoundsManifest.PlaybackType loopType =
          clip.loop() ? GeometryBoundsManifest.PlaybackType.LOOP : GeometryBoundsManifest.PlaybackType.PLAIN;
      animEntries.put(
          clip.name(),
          new GeometryBoundsManifest.AnimationBoundsEntry(
              loopType, clip.worldUnitsPerCycle(), clipBounds.min(), clipBounds.max()));
    }

    if (defaultBounds == null) {
      defaultBounds = computeStaticVertexBounds();
    }
    return new GeometryBoundsManifest.ModelBoundsEntry(
        defaultBounds.min(), defaultBounds.max(), Collections.unmodifiableMap(new LinkedHashMap<>(animEntries)));
  }

  private GeometryBoundsManifest.AxisBounds computeStaticVertexBounds() {
    Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
    Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
    Vector3f point = new Vector3f();

    int vCount = vertexCount();
    for (int v = 0; v < vCount; v++) {
      point.set(vertices[v * 3], vertices[v * 3 + 1], vertices[v * 3 + 2]);
      min.min(point);
      max.max(point);
    }
    return GeometryBoundsManifest.AxisBounds.fromMaximizedXy(min, max);
  }

  private GeometryBoundsManifest.AxisBounds computeClipBounds(
      int clipIndex, GltfSceneGraph.AnimationClip clip, GltfSceneGraph.Scratch scratch, Matrix4f[] jointMatrices) {
    Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
    Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
    Vector3f pos = new Vector3f();
    Vector3f transformed = new Vector3f();
    Vector3f accum = new Vector3f();
    int vCount = vertexCount();
    byte[] joints = boneIndices;
    float[] weights = boneWeights;
    float[] timestamps = clip.distinctKeyframeTimes();
    // For LOOP clips whose final keyframe t == durationSeconds duplicates t == 0, evaluate [0 .. durationSeconds).
    int sampleLimit =
        (clip.loop()
                && timestamps.length > 1
                && Math.abs(timestamps[timestamps.length - 1] - clip.durationSeconds()) < 1e-6f)
            ? timestamps.length - 1
            : timestamps.length;

    for (int s = 0; s < sampleLimit; s++) {
      sceneGraph.evaluateJointsAtTime(clipIndex, timestamps[s], scratch, jointMatrices);
      for (int vert = 0; vert < vCount; vert++) {
        pos.set(vertices[vert * 3], vertices[vert * 3 + 1], vertices[vert * 3 + 2]);
        if (joints != null && weights != null) {
          accum.zero();
          int base = vert * BONES_PER_VERTEX;
          for (int i = 0; i < BONES_PER_VERTEX; i++) {
            float weight = weights[base + i];
            if (weight <= 0.0f) {
              continue;
            }
            int boneIdx = Byte.toUnsignedInt(joints[base + i]);
            if (boneIdx < jointMatrices.length) {
              jointMatrices[boneIdx].transformPosition(pos, transformed);
              accum.fma(weight, transformed);
            } else {
              accum.fma(weight, pos);
            }
          }
          min.min(accum);
          max.max(accum);
        } else {
          min.min(pos);
          max.max(pos);
        }
      }
    }
    return GeometryBoundsManifest.AxisBounds.fromMaximizedXy(min, max);
  }
}
