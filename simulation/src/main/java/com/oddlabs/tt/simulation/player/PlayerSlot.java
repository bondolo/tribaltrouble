package com.oddlabs.tt.simulation.player;

import com.oddlabs.tt.base.model.AIDifficulty;
import org.jspecify.annotations.Nullable;

/// Slot configuration holding player type, team, tribe, and readiness.
public final class PlayerSlot {
  private final int slot;

  private SlotType type = SlotType.OPEN;
  private int rating;
  private boolean ready;
  private @Nullable PlayerInfo player_info;
  private @Nullable Integer host_id;
  private AIDifficulty ai_difficulty = AIDifficulty.NONE;
  private @Nullable Boolean network_peer = null;

  public PlayerSlot(int slot) {
    this.slot = slot;
  }

  public static boolean isValidType(SlotType type) {
    return type == SlotType.HUMAN || type == SlotType.AI;
  }

  public void setRating(int rating) {
    this.rating = rating;
  }

  public void setType(SlotType type) {
    this.type = type;
  }

  public void setAIDifficulty(AIDifficulty ai_difficulty) {
    this.ai_difficulty = ai_difficulty;
  }

  public void setHostId(@Nullable Integer host_id) {
    this.host_id = host_id;
  }

  public void setReady(boolean ready) {
    this.ready = ready;
  }

  public int getSlot() {
    return slot;
  }

  public void setInfo(@Nullable PlayerInfo player_info) {
    this.player_info = player_info;
  }

  public @Nullable PlayerInfo getInfo() {
    return player_info;
  }

  public boolean isReady() {
    return ready;
  }

  public @Nullable Integer getHostId() {
    return host_id;
  }

  public AIDifficulty getAIDifficulty() {
    return ai_difficulty;
  }

  public SlotType getType() {
    return type;
  }

  public int getRating() {
    return rating;
  }

  public boolean isNetworkPeer() {
    if (network_peer != null) {
      return network_peer;
    }
    return type == SlotType.HUMAN;
  }

  public void setNetworkPeer(boolean network_peer) {
    this.network_peer = network_peer;
  }

  @Override
  public String toString() {
    return String.valueOf(player_info);
  }
}
