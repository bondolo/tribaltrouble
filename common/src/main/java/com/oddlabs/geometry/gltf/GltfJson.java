package com.oddlabs.geometry.gltf;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.micronaut.serde.annotation.Serdeable;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Micronaut Serde DTO definitions for glTF 2.0 (`.gltf` and `.glb`) documents.
public final class GltfJson {
  private GltfJson() {}

  /// Top-level glTF 2.0 document structure.
  @Serdeable
  public record Document(
      @Nullable Asset asset,
      @Nullable Integer scene,
      @Nullable List<SceneDef> scenes,
      @Nullable List<NodeDef> nodes,
      @Nullable List<MeshDef> meshes,
      @Nullable List<SkinDef> skins,
      @Nullable List<AnimationDef> animations,
      @Nullable List<MaterialDef> materials,
      @Nullable List<TextureDef> textures,
      @Nullable List<ImageDef> images,
      @Nullable List<Accessor> accessors,
      @Nullable List<BufferView> bufferViews,
      @Nullable List<BufferDef> buffers,
      @Nullable RootExtensions extensions) {}

  /// glTF asset header metadata.
  @Serdeable
  public record Asset(String version, @Nullable String minVersion, @Nullable String generator) {}

  /// glTF scene root node list.
  @Serdeable
  public record SceneDef(@Nullable String name, @Nullable List<Integer> nodes) {}

  /// glTF binary buffer descriptor.
  @Serdeable
  public record BufferDef(int byteLength, @Nullable String uri) {}

  /// Contiguous slice of a glTF binary buffer.
  @Serdeable
  public record BufferView(int buffer, @Nullable Integer byteOffset, int byteLength, @Nullable Integer byteStride) {}

  /// Typed view into a {@link BufferView}.
  @Serdeable
  public record Accessor(
      @Nullable Integer bufferView,
      @Nullable Integer byteOffset,
      int componentType,
      @Nullable Boolean normalized,
      int count,
      String type,
      @Nullable SparseAccessor sparse) {}

  /// Sparse accessor override table.
  @Serdeable
  public record SparseAccessor(int count, @Nullable SparseIndices indices, @Nullable SparseValues values) {}

  /// Buffer-view reference for sparse accessor indices.
  @Serdeable
  public record SparseIndices(int bufferView, @Nullable Integer byteOffset, int componentType) {}

  /// Buffer-view reference for sparse accessor values.
  @Serdeable
  public record SparseValues(int bufferView, @Nullable Integer byteOffset) {}

  /// Named mesh containing one or more geometry primitives.
  @Serdeable
  public record MeshDef(@Nullable String name, List<Primitive> primitives) {}

  /// Single drawable triangle primitive with vertex attributes and optional `KHR_materials_variants` mappings.
  @Serdeable
  public record Primitive(
      Map<String, Integer> attributes,
      @Nullable Integer indices,
      @Nullable Integer material,
      @Nullable Integer mode,
      @Nullable PrimitiveExtensions extensions) {}

  /// Scene-graph node carrying optional local TRS or column-major `matrix`, mesh, skin, and children.
  @Serdeable
  public record NodeDef(
      @Nullable String name,
      @Nullable Integer mesh,
      @Nullable Integer skin,
      @Nullable List<Integer> children,
      @Nullable List<Float> matrix,
      @Nullable List<Float> translation,
      @Nullable List<Float> rotation,
      @Nullable List<Float> scale) {}

  /// Skeletal joint table and optional `inverseBindMatrices` accessor reference.
  @Serdeable
  public record SkinDef(
      @Nullable String name, @Nullable Integer inverseBindMatrices, @Nullable Integer skeleton, List<Integer> joints) {}

  /// Keyframe animation clip containing TRS channels, samplers, and vendor-namespaced playback extras.
  @Serdeable
  public record AnimationDef(
      @Nullable String name, List<Channel> channels, List<Sampler> samplers, @Nullable AnimationExtras extras) {}

  /// Animation channel targeting a node TRS property.
  @Serdeable
  public record Channel(int sampler, Target target) {}

  /// Target node and property path (`translation`, `rotation`, `scale`, or `weights`).
  @Serdeable
  public record Target(@Nullable Integer node, String path) {}

  /// Keyframe input/output accessor pair and interpolation mode (`LINEAR`, `STEP`, `CUBICSPLINE`).
  @Serdeable
  public record Sampler(int input, int output, @Nullable String interpolation) {}

  /// Vendor-namespaced container on `animation.extras`.
  @Serdeable
  public record AnimationExtras(@Nullable OddlabsAnimationExtras oddlabs) {}

  /// Tribal Trouble animation loop and world-units-per-cycle metadata under `extras.oddlabs`.
  @Serdeable
  public record OddlabsAnimationExtras(@Nullable Boolean loop, @Nullable Float worldUnitsPerCycle) {}

  /// glTF 2.0 `pbrMetallicRoughness` material definition with extensions and vendor-namespaced extras.
  @Serdeable
  public record MaterialDef(
      @Nullable String name,
      @Nullable PbrMetallicRoughness pbrMetallicRoughness,
      @Nullable TextureInfo normalTexture,
      @Nullable TextureInfo occlusionTexture,
      @Nullable TextureInfo emissiveTexture,
      @Nullable List<Float> emissiveFactor,
      @Nullable String alphaMode,
      @Nullable Float alphaCutoff,
      @Nullable Boolean doubleSided,
      @Nullable MaterialExtensions extensions,
      @Nullable MaterialExtras extras) {}

  /// Metallic-roughness material block referencing `baseColorTexture` and `metallicRoughnessTexture`.
  @Serdeable
  public record PbrMetallicRoughness(
      @Nullable List<Float> baseColorFactor,
      @Nullable Float metallicFactor,
      @Nullable Float roughnessFactor,
      @Nullable TextureInfo baseColorTexture,
      @Nullable TextureInfo metallicRoughnessTexture) {}

  /// Material-level glTF extensions container.
  @Serdeable
  public record MaterialExtensions(
      @JsonProperty("KHR_materials_emissive_strength") @Nullable EmissiveStrengthExtension emissiveStrength) {}

  /// `KHR_materials_emissive_strength` HDR emissive multiplier extension.
  @Serdeable
  public record EmissiveStrengthExtension(@Nullable Float emissiveStrength) {}

  /// Texture index reference on a material slot.
  @Serdeable
  public record TextureInfo(int index) {}

  /// glTF texture binding an image source to an optional sampler.
  @Serdeable
  public record TextureDef(@Nullable Integer sampler, @Nullable Integer source) {}

  /// External or buffer-backed image descriptor.
  @Serdeable
  public record ImageDef(
      @Nullable String name, @Nullable String uri, @Nullable Integer bufferView, @Nullable String mimeType) {}

  /// Vendor-namespaced container on `material.extras`.
  @Serdeable
  public record MaterialExtras(@Nullable OddlabsMaterialExtras oddlabs) {}

  /// Tribal Trouble team-mask and procedural generator metadata under `extras.oddlabs`.
  @Serdeable
  public record OddlabsMaterialExtras(@Nullable String teamMask, @Nullable String generator) {}

  /// Root-level glTF extensions container.
  @Serdeable
  public record RootExtensions(@JsonProperty("KHR_materials_variants") @Nullable VariantsRoot materialsVariants) {}

  /// Root `KHR_materials_variants` variant declaration list.
  @Serdeable
  public record VariantsRoot(List<VariantName> variants) {}

  /// Named material variant entry.
  @Serdeable
  public record VariantName(String name) {}

  /// Primitive-level glTF extensions container.
  @Serdeable
  public record PrimitiveExtensions(
      @JsonProperty("KHR_materials_variants") @Nullable VariantsPrimitive materialsVariants) {}

  /// Primitive `KHR_materials_variants` material-to-variant index mappings.
  @Serdeable
  public record VariantsPrimitive(List<VariantMapping> mappings) {}

  /// Maps a glTF material index to one or more variant indices.
  @Serdeable
  public record VariantMapping(int material, List<Integer> variants) {}
}
