package com.oddlabs.tt.base.model;

import io.micronaut.serde.annotation.Serdeable;

/// Procedural island map sizes. Keep declaration order aligned with map-code indices.
@Serdeable
public enum MapSize {
  SMALL(256),
  MEDIUM(512),
  LARGE(1024);

  private final int metersPerWorld;

  MapSize(int metersPerWorld) {
    this.metersPerWorld = metersPerWorld;
  }

  public int metersPerWorld() {
    return metersPerWorld;
  }
}
