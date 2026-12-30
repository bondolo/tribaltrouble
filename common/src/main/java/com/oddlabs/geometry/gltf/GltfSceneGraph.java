package com.oddlabs.geometry.gltf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/// Immutable Z-up glTF 2.0 scene-node hierarchy, skeletal joint binding table, and sparse TRS keyframe evaluator.
public final class GltfSceneGraph {

  /// Scene-graph node in Tribal Trouble Z-up coordinates (`+X` forward, `+Y` left, `+Z` up).
  public record Node(
      String name,
      int parentIndex,
      boolean hasExplicitMatrix,
      Matrix4fc explicitLocalMatrix,
      Vector3fc restTranslation,
      Quaternionfc restRotation,
      Vector3fc restScale) {}

  /// Animated TRS property path on a scene-graph node.
  public enum TargetPath {
    TRANSLATION,
    ROTATION,
    SCALE
  }

  /// glTF 2.0 keyframe sampler interpolation mode.
  public enum Interpolation {
    STEP,
    LINEAR,
    CUBICSPLINE
  }

  /// Single sparse keyframe channel targeting one node's translation, rotation, or scale.
  public record Channel(int targetNode, TargetPath path, Interpolation interpolation, float[] times, float[] values) {}

  /// Named glTF 2.0 animation clip with sparse TRS channels, duration, and playback metadata.
  public record AnimationClip(
      String name,
      boolean loop,
      float worldUnitsPerCycle,
      float durationSeconds,
      Channel[] channels,
      float[] distinctKeyframeTimes) {}

  /// Per-instance scratch buffers avoiding heap allocations during runtime skeletal and socket evaluation.
  public static final class Scratch {
    private final Vector3f[] translations;
    private final Quaternionf[] rotations;
    private final Vector3f[] scales;
    private final boolean[] overriddenTrs;
    private final Matrix4f[] worldMatrices;
    private final int[] ancestorChain;
    private final Matrix4f localScratch = new Matrix4f();
    private final Vector3f vecScratch = new Vector3f();
    private final Vector3f vecTan0 = new Vector3f();
    private final Vector3f vecV1 = new Vector3f();
    private final Vector3f vecTan1 = new Vector3f();
    private final Quaternionf quatA = new Quaternionf();
    private final Quaternionf quatB = new Quaternionf();
    private float @Nullable [] cachedTimesRef;
    private int cachedSegmentIndex;

    private Scratch(int nodeCount) {
      this.translations = new Vector3f[nodeCount];
      this.rotations = new Quaternionf[nodeCount];
      this.scales = new Vector3f[nodeCount];
      this.overriddenTrs = new boolean[nodeCount];
      this.worldMatrices = new Matrix4f[nodeCount];
      this.ancestorChain = new int[nodeCount];
      for (int i = 0; i < nodeCount; i++) {
        this.translations[i] = new Vector3f();
        this.rotations[i] = new Quaternionf();
        this.scales[i] = new Vector3f(1.0f, 1.0f, 1.0f);
        this.worldMatrices[i] = new Matrix4f();
      }
    }
  }

  private static final Channel[] NO_CHANNELS = new Channel[0];

  private final Node[] nodes;
  private final int[] topologicalOrder;
  private final Matrix4fc[] restWorldMatrices;
  private final int[] jointNodes;
  private final Matrix4fc[] inverseBindMatrices;
  private final AnimationClip[] clips;
  private final Channel[][][] clipChannelsByNode;
  private final String[] clipNames;
  private final Map<String, Integer> clipIndexByLowerName;
  private final Map<String, Integer> nodeIndexByExactName;

  public GltfSceneGraph(
      Node[] nodes, int[] topologicalOrder, int[] jointNodes, Matrix4fc[] inverseBindMatrices, AnimationClip[] clips) {
    if (jointNodes.length != inverseBindMatrices.length) {
      throw new IllegalArgumentException("jointNodes and inverseBindMatrices length mismatch");
    }
    this.nodes = nodes.clone();
    this.topologicalOrder = topologicalOrder.clone();
    this.jointNodes = jointNodes.clone();
    this.inverseBindMatrices = inverseBindMatrices.clone();
    this.clips = clips.clone();
    this.clipNames = new String[clips.length];
    this.clipChannelsByNode = buildChannelsByNode(clips, nodes.length);

    Map<String, Integer> clipMap = new HashMap<>(clips.length);
    for (int i = 0; i < clips.length; i++) {
      String cName = clips[i].name();
      this.clipNames[i] = cName;
      clipMap.putIfAbsent(cName.toLowerCase(Locale.ROOT), i);
    }
    this.clipIndexByLowerName = Collections.unmodifiableMap(clipMap);

    Map<String, Integer> nodeMap = new HashMap<>(nodes.length);
    for (int i = 0; i < nodes.length; i++) {
      String nName = nodes[i].name();
      if (!nName.isEmpty()) {
        nodeMap.putIfAbsent(nName, i);
      }
    }
    this.nodeIndexByExactName = Collections.unmodifiableMap(nodeMap);

    Matrix4f[] restWorlds = new Matrix4f[nodes.length];
    Matrix4f localTmp = new Matrix4f();
    for (int nodeIdx : topologicalOrder) {
      Node node = nodes[nodeIdx];
      if (node.hasExplicitMatrix()) {
        localTmp.set(node.explicitLocalMatrix());
      } else {
        localTmp.translationRotateScale(node.restTranslation(), node.restRotation(), node.restScale());
      }
      int parent = node.parentIndex();
      restWorlds[nodeIdx] = parent >= 0 ? new Matrix4f(restWorlds[parent]).mul(localTmp) : new Matrix4f(localTmp);
    }
    this.restWorldMatrices = restWorlds;
  }

  public Scratch createScratch() {
    return new Scratch(nodes.length);
  }

  public int nodeCount() {
    return nodes.length;
  }

  public int jointCount() {
    return jointNodes.length;
  }

  public boolean isSkinned() {
    return jointNodes.length > 0;
  }

  public int clipCount() {
    return clips.length;
  }

  public AnimationClip clip(int index) {
    return clips[index];
  }

  public String[] clipNames() {
    return clipNames.clone();
  }

  /// Resolves a clip index by case-insensitive name, returning `-1` if absent.
  public int findClipIndex(String name) {
    Integer found = clipIndexByLowerName.get(name.toLowerCase(Locale.ROOT));
    return found != null ? found : -1;
  }

  /// Finds a node index by exact name or legacy space-delimited suffix (e.g. `"Prop1"` matching `"warrior Prop1"`).
  public int findNodeIndex(String name) {
    Integer exact = nodeIndexByExactName.get(name);
    if (exact != null) {
      return exact;
    }
    for (int i = 0; i < nodes.length; i++) {
      String candidate = nodes[i].name();
      if (candidate.endsWith(name)
          && (candidate.length() == name.length() || candidate.charAt(candidate.length() - name.length() - 1) == ' ')) {
        return i;
      }
    }
    return -1;
  }

  public boolean hasNode(String name) {
    return findNodeIndex(name) >= 0;
  }

  public Matrix4fc restWorldMatrix(int nodeIndex) {
    return restWorldMatrices[nodeIndex];
  }

  /// Evaluates joint skinning matrices (`W_joint * IBM_joint`) at `animTicks` (in world-unit/cycle ticks).
  public boolean evaluateJoints(int clipIndex, float animTicks, Scratch scratch, Matrix4f[] destJoints) {
    if (jointNodes.length == 0) {
      return false;
    }
    if (clips.length == 0) {
      int count = Math.min(destJoints.length, jointNodes.length);
      for (int j = 0; j < count; j++) {
        destJoints[j].set(restWorldMatrices[jointNodes[j]]).mul(inverseBindMatrices[j]);
      }
      return true;
    }
    if (clipIndex < 0 || clipIndex >= clips.length) {
      return false;
    }
    AnimationClip clip = clips[clipIndex];
    float sampleTime = resolveSampleTime(clip, animTicks);
    return evaluateJointsAtTime(clipIndex, sampleTime, scratch, destJoints);
  }

  /// Evaluates joint skinning matrices at an explicit clip timestamp `sampleTimeSeconds`.
  public boolean evaluateJointsAtTime(int clipIndex, float sampleTimeSeconds, Scratch scratch, Matrix4f[] destJoints) {
    if (jointNodes.length == 0 || clipIndex < 0 || clipIndex >= clips.length) {
      return false;
    }
    evaluateWorldMatricesAtTime(clips[clipIndex], sampleTimeSeconds, scratch);
    int count = Math.min(destJoints.length, jointNodes.length);
    for (int j = 0; j < count; j++) {
      scratch.worldMatrices[jointNodes[j]].mul(inverseBindMatrices[j], destJoints[j]);
    }
    return true;
  }

  private static Channel[][][] buildChannelsByNode(AnimationClip[] clips, int nodeCount) {
    Channel[][][] result = new Channel[clips.length][nodeCount][];
    for (int c = 0; c < clips.length; c++) {
      Channel[] clipChannels = clips[c].channels();
      @SuppressWarnings("unchecked")
      List<Channel>[] grouped = new List[nodeCount];
      for (Channel channel : clipChannels) {
        int target = channel.targetNode();
        if (target < 0 || target >= nodeCount) {
          continue;
        }
        if (grouped[target] == null) {
          grouped[target] = new ArrayList<>(3);
        }
        grouped[target].add(channel);
      }
      for (int n = 0; n < nodeCount; n++) {
        List<Channel> list = grouped[n];
        result[c][n] = list != null ? list.toArray(Channel[]::new) : NO_CHANNELS;
      }
    }
    return result;
  }

  /// Evaluates the model-space transform of `nodeIndex` (bone or `socket_*` node) at `animTicks` along only its
  /// ancestor chain.
  public boolean evaluateNodeWorld(int nodeIndex, int clipIndex, float animTicks, Scratch scratch, Matrix4f dest) {
    if (nodeIndex < 0 || nodeIndex >= nodes.length) {
      return false;
    }
    if (clips.length == 0) {
      dest.set(restWorldMatrices[nodeIndex]);
      return true;
    }
    if (clipIndex < 0 || clipIndex >= clips.length) {
      return false;
    }
    float sampleTime = resolveSampleTime(clips[clipIndex], animTicks);
    evaluateAncestorChainAtTime(nodeIndex, clipIndex, sampleTime, scratch, dest);
    return true;
  }

  private void evaluateAncestorChainAtTime(
      int nodeIndex, int clipIndex, float sampleTime, Scratch scratch, Matrix4f dest) {
    int depth = 0;
    int cur = nodeIndex;
    while (cur >= 0) {
      scratch.ancestorChain[depth++] = cur;
      cur = nodes[cur].parentIndex();
    }
    Channel[][] byNode = clipChannelsByNode[clipIndex];
    for (int d = depth - 1; d >= 0; d--) {
      int idx = scratch.ancestorChain[d];
      Node node = nodes[idx];
      Channel[] nodeChannels = byNode[idx];
      if (nodeChannels.length == 0) {
        if (node.hasExplicitMatrix()) {
          scratch.localScratch.set(node.explicitLocalMatrix());
        } else {
          scratch.localScratch.translationRotateScale(node.restTranslation(), node.restRotation(), node.restScale());
        }
      } else {
        Vector3f tr = scratch.translations[idx].set(node.restTranslation());
        Quaternionf rot = scratch.rotations[idx].set(node.restRotation());
        Vector3f sc = scratch.scales[idx].set(node.restScale());
        boolean anySampled = false;
        for (Channel channel : nodeChannels) {
          if (channel.times().length == 0) {
            continue;
          }
          anySampled = true;
          switch (channel.path()) {
            case TRANSLATION -> sampleVec3(channel, sampleTime, scratch, tr);
            case SCALE -> sampleVec3(channel, sampleTime, scratch, sc);
            case ROTATION -> sampleQuat(channel, sampleTime, scratch, rot);
          }
        }
        if (!anySampled && node.hasExplicitMatrix()) {
          scratch.localScratch.set(node.explicitLocalMatrix());
        } else {
          scratch.localScratch.translationRotateScale(tr, rot, sc);
        }
      }
      if (d == depth - 1) {
        dest.set(scratch.localScratch);
      } else {
        dest.mul(scratch.localScratch);
      }
    }
  }

  private static float resolveSampleTime(AnimationClip clip, float animTicks) {
    float duration = clip.durationSeconds();
    if (duration <= 0.0f) {
      return 0.0f;
    }
    float wpc = clip.worldUnitsPerCycle();
    float normalized = wpc > 0.0f ? (animTicks / wpc) : animTicks;
    if (clip.loop()) {
      float wrapped = normalized - (float) Math.floor(normalized);
      return wrapped * duration;
    }
    return Math.clamp(normalized, 0.0f, 1.0f) * duration;
  }

  private void evaluateWorldMatricesAtTime(AnimationClip clip, float sampleTime, Scratch scratch) {
    for (int i = 0; i < nodes.length; i++) {
      Node node = nodes[i];
      scratch.translations[i].set(node.restTranslation());
      scratch.rotations[i].set(node.restRotation());
      scratch.scales[i].set(node.restScale());
      scratch.overriddenTrs[i] = false;
    }

    for (Channel channel : clip.channels()) {
      int target = channel.targetNode();
      if (target < 0 || target >= nodes.length || channel.times().length == 0) {
        continue;
      }
      scratch.overriddenTrs[target] = true;
      switch (channel.path()) {
        case TRANSLATION -> sampleVec3(channel, sampleTime, scratch, scratch.translations[target]);
        case SCALE -> sampleVec3(channel, sampleTime, scratch, scratch.scales[target]);
        case ROTATION -> sampleQuat(channel, sampleTime, scratch, scratch.rotations[target]);
      }
    }

    for (int nodeIdx : topologicalOrder) {
      Node node = nodes[nodeIdx];
      if (node.hasExplicitMatrix() && !scratch.overriddenTrs[nodeIdx]) {
        scratch.localScratch.set(node.explicitLocalMatrix());
      } else {
        scratch.localScratch.translationRotateScale(
            scratch.translations[nodeIdx], scratch.rotations[nodeIdx], scratch.scales[nodeIdx]);
      }
      int parent = node.parentIndex();
      if (parent >= 0) {
        scratch.worldMatrices[parent].mul(scratch.localScratch, scratch.worldMatrices[nodeIdx]);
      } else {
        scratch.worldMatrices[nodeIdx].set(scratch.localScratch);
      }
    }
  }

  private static void sampleVec3(Channel channel, float t, Scratch scratch, Vector3f dest) {
    float[] times = channel.times();
    float[] vals = channel.values();
    boolean cubic = channel.interpolation() == Interpolation.CUBICSPLINE;
    int valueOffset = cubic ? 3 : 0;
    int frameStride = cubic ? 9 : 3;

    if (times.length == 1 || t <= times[0]) {
      dest.set(vals[valueOffset], vals[valueOffset + 1], vals[valueOffset + 2]);
      return;
    }
    int last = times.length - 1;
    if (t >= times[last]) {
      int base = last * frameStride + valueOffset;
      dest.set(vals[base], vals[base + 1], vals[base + 2]);
      return;
    }

    int idx = resolveSegment(scratch, times, t);
    int b0 = idx * frameStride + valueOffset;
    if (channel.interpolation() == Interpolation.STEP) {
      dest.set(vals[b0], vals[b0 + 1], vals[b0 + 2]);
      return;
    }
    float dt = times[idx + 1] - times[idx];
    float alpha = dt > 1e-8f ? Math.clamp((t - times[idx]) / dt, 0.0f, 1.0f) : 0.0f;
    if (cubic) {
      // glTF 2.0 §3.7.4 Hermite cubic spline: v(t) = (2s^3 - 3s^2 + 1)v0 + dt*(s^3 - 2s^2 + s)b0 + (-2s^3 + 3s^2)v1 +
      // dt*(s^3 - s^2)a1
      int outTan0 = idx * frameStride + 6;
      int inTan1 = (idx + 1) * frameStride;
      int v1 = (idx + 1) * frameStride + 3;
      scratch.vecScratch.set(vals[b0], vals[b0 + 1], vals[b0 + 2]);
      scratch.vecTan0.set(vals[outTan0], vals[outTan0 + 1], vals[outTan0 + 2]).mul(dt);
      scratch.vecV1.set(vals[v1], vals[v1 + 1], vals[v1 + 2]);
      scratch.vecTan1.set(vals[inTan1], vals[inTan1 + 1], vals[inTan1 + 2]).mul(dt);
      scratch.vecScratch.hermite(scratch.vecTan0, scratch.vecV1, scratch.vecTan1, alpha, dest);
      return;
    }

    int b1 = (idx + 1) * frameStride;
    dest.set(vals[b0], vals[b0 + 1], vals[b0 + 2])
        .lerp(scratch.vecScratch.set(vals[b1], vals[b1 + 1], vals[b1 + 2]), alpha);
  }

  private static void sampleQuat(Channel channel, float t, Scratch scratch, Quaternionf dest) {
    float[] times = channel.times();
    float[] vals = channel.values();
    boolean cubic = channel.interpolation() == Interpolation.CUBICSPLINE;
    int valueOffset = cubic ? 4 : 0;
    int frameStride = cubic ? 12 : 4;

    if (times.length == 1 || t <= times[0]) {
      dest.set(vals[valueOffset], vals[valueOffset + 1], vals[valueOffset + 2], vals[valueOffset + 3]).normalize();
      return;
    }
    int last = times.length - 1;
    if (t >= times[last]) {
      int base = last * frameStride + valueOffset;
      dest.set(vals[base], vals[base + 1], vals[base + 2], vals[base + 3]).normalize();
      return;
    }

    int idx = resolveSegment(scratch, times, t);
    int b0 = idx * frameStride + valueOffset;
    Quaternionf q0Scratch = scratch.quatA;
    Quaternionf q1Scratch = scratch.quatB;
    q0Scratch.set(vals[b0], vals[b0 + 1], vals[b0 + 2], vals[b0 + 3]).normalize();
    if (channel.interpolation() == Interpolation.STEP) {
      dest.set(q0Scratch);
      return;
    }

    float dt = times[idx + 1] - times[idx];
    float alpha = dt > 1e-8f ? Math.clamp((t - times[idx]) / dt, 0.0f, 1.0f) : 0.0f;
    if (cubic) {
      float s2 = alpha * alpha;
      float s3 = s2 * alpha;
      float h00 = 2.0f * s3 - 3.0f * s2 + 1.0f;
      float h10 = dt * (s3 - 2.0f * s2 + alpha);
      float h01 = -2.0f * s3 + 3.0f * s2;
      float h11 = dt * (s3 - s2);
      int outTan0 = idx * frameStride + 8;
      int inTan1 = (idx + 1) * frameStride;
      int v1 = (idx + 1) * frameStride + 4;
      dest.set(
              h00 * vals[b0] + h10 * vals[outTan0] + h01 * vals[v1] + h11 * vals[inTan1],
              h00 * vals[b0 + 1] + h10 * vals[outTan0 + 1] + h01 * vals[v1 + 1] + h11 * vals[inTan1 + 1],
              h00 * vals[b0 + 2] + h10 * vals[outTan0 + 2] + h01 * vals[v1 + 2] + h11 * vals[inTan1 + 2],
              h00 * vals[b0 + 3] + h10 * vals[outTan0 + 3] + h01 * vals[v1 + 3] + h11 * vals[inTan1 + 3])
          .normalize();
      return;
    }

    int b1 = (idx + 1) * frameStride;
    q1Scratch.set(vals[b1], vals[b1 + 1], vals[b1 + 2], vals[b1 + 3]).normalize();
    q0Scratch.slerp(q1Scratch, alpha, dest).normalize();
  }

  private static int resolveSegment(Scratch scratch, float[] times, float t) {
    int maxSeg = times.length - 2;
    if (scratch.cachedTimesRef == times) {
      int cached = scratch.cachedSegmentIndex;
      if (cached >= 0 && cached <= maxSeg && t >= times[cached] && t < times[cached + 1]) {
        return cached;
      }
      int next = cached + 1;
      if (next >= 0 && next <= maxSeg && t >= times[next] && t < times[next + 1]) {
        scratch.cachedSegmentIndex = next;
        return next;
      }
    }
    int found = findSegment(times, t);
    scratch.cachedTimesRef = times;
    scratch.cachedSegmentIndex = found;
    return found;
  }

  private static int findSegment(float[] times, float t) {
    int idx = Arrays.binarySearch(times, t);
    if (idx >= 0) {
      return Math.min(idx, times.length - 2);
    }
    int insertion = -idx - 1;
    return Math.clamp(insertion - 1, 0, times.length - 2);
  }
}
