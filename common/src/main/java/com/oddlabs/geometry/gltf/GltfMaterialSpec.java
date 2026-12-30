package com.oddlabs.geometry.gltf;

import org.jspecify.annotations.Nullable;

/// Validated glTF 2.0 material variant specification driving runtime PBR textures and render state.
public record GltfMaterialSpec(
    String albedoTexture,
    @Nullable String teamTexture,
    @Nullable String normalTexture,
    @Nullable String ormTexture,
    @Nullable String emissiveTexture,
    AlphaMode alphaMode,
    float alphaCutoff,
    boolean doubleSided,
    float emissiveStrength) {

  /// Standard glTF 2.0 material alpha rendering modes.
  public enum AlphaMode {
    OPAQUE,
    MASK,
    BLEND
  }
}
