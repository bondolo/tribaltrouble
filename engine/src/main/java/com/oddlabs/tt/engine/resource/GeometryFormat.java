package com.oddlabs.tt.engine.resource;

/// Supported runtime 3D sprite geometry container formats.
public enum GeometryFormat {
  BINSPRITE(".binsprite", "BINSPRITE"),
  GLB(".glb", "GLB");

  private final String extension;
  private final String label;

  GeometryFormat(String extension, String label) {
    this.extension = extension;
    this.label = label;
  }

  public String extension() {
    return extension;
  }

  public String label() {
    return label;
  }
}
