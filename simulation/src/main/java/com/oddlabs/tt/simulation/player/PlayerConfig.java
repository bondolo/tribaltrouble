package com.oddlabs.tt.simulation.player;

import java.util.List;
import org.jspecify.annotations.Nullable;

/// Configuration for creating and initializing a player within a simulation world.
///
/// @param info the player identification and tribe info
/// @param commandExecutor optional custom command executor for domain action dispatch, or null for default local
///   execution
/// @param controllerType controller type determining starting unit placement and control mode
/// @param unitInfo optional starting base and army specification, or null if no units should be spawned
/// @param chieftainName optional custom name for the starting chieftain, or null
public record PlayerConfig(
    PlayerInfo info,
    @Nullable PlayerCommandExecutor commandExecutor,
    PlayerControllerType controllerType,
    @Nullable UnitInfo unitInfo,
    @Nullable String chieftainName) {

  /// Convenience constructor creating a player config with default local action dispatch and no starting units.
  public PlayerConfig(PlayerInfo info) {
    this(info, null, PlayerControllerType.HUMAN, null, null);
  }

  /// Convenience constructor creating a player config with custom command executor and no starting units.
  public PlayerConfig(PlayerInfo info, @Nullable PlayerCommandExecutor commandExecutor) {
    this(info, commandExecutor, PlayerControllerType.HUMAN, null, null);
  }

  /// Convenience constructor creating a player config with controller type, starting units, and default local command
  /// execution.
  public PlayerConfig(PlayerInfo info, PlayerControllerType controllerType, @Nullable UnitInfo unitInfo) {
    this(info, null, controllerType, unitInfo, null);
  }

  /// Creates a list of configs from player infos with default local interfaces and no starting units.
  public static List<PlayerConfig> from(List<PlayerInfo> playerInfos) {
    return playerInfos.stream().map(PlayerConfig::new).toList();
  }
}
