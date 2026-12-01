package com.oddlabs.tt.base.model;

import io.micronaut.serde.annotation.Serdeable;

/// Landscape terrain types. Keep declaration order aligned with map-code indices.
@Serdeable
public enum Terrain {
  NATIVE,
  VIKING
}
