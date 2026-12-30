package com.oddlabs.tt.client.render;

/// Skeletal animation clips for unit and humanoid scenery sprites, pairing legacy ordinal order with canonical glTF
/// clip names.
enum UnitAnimation {
  IDLING("idle"),
  MOVING("run"),
  THROWING("attack"),
  DYING("die"),
  MAGIC("magic"),
  THOR("thor");

  private final String clipName;

  UnitAnimation(String clipName) {
    this.clipName = clipName;
  }

  String clipName() {
    return clipName;
  }
}
