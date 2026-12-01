package com.oddlabs.tt.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.model.Difficulty;
import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.simulation.landscape.FlatLandscape;
import com.oddlabs.tt.simulation.landscape.Landscape;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.landscape.WorldParameters;
import com.oddlabs.tt.simulation.model.Action;
import com.oddlabs.tt.simulation.model.Building;
import com.oddlabs.tt.simulation.model.BuildingType;
import com.oddlabs.tt.simulation.model.MagicType;
import com.oddlabs.tt.simulation.model.Target;
import com.oddlabs.tt.simulation.model.Unit;
import com.oddlabs.tt.simulation.model.UnitType;
import com.oddlabs.tt.simulation.model.WeaponTier;
import com.oddlabs.tt.simulation.player.Player;
import com.oddlabs.tt.simulation.player.PlayerCommand;
import com.oddlabs.tt.simulation.player.PlayerCommandExecutor;
import com.oddlabs.tt.simulation.player.PlayerConfig;
import com.oddlabs.tt.simulation.player.PlayerInfo;
import com.oddlabs.util.Color;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/// Unit tests verifying that AI controllers dispatch all commands through {@link PlayerCommandExecutor} and do not
/// register with the world's real-time animation manager upon construction.
final class AIDecouplingTest {

  private static final class RecordingCommandExecutor implements PlayerCommandExecutor {
    final List<PlayerCommand> commands = new ArrayList<>();

    @Override
    public void execute(PlayerCommand command) {
      commands.add(command);
    }
  }

  private World world;
  private Player player;
  private RecordingCommandExecutor recordingExecutor;

  @BeforeEach
  void setUp() {
    int gridSize = 32;
    Landscape landscape = FlatLandscape.create(gridSize, FlatLandscape.generateStartingLocations(2, 20, 10.0f, 40.0f));
    WorldParameters worldParams = new WorldParameters("1", 5, 20);

    List<PlayerInfo> playerInfos =
        List.of(new PlayerInfo(0, Tribe.VIKINGS, "VikingAI"), new PlayerInfo(1, Tribe.NATIVES, "NativePlayer"));

    Color.Linear[] playerColors =
        new Color.Linear[] {new Color.Linear(1f, 0f, 0f, 1f), new Color.Linear(0f, 0f, 1f, 1f)};

    recordingExecutor = new RecordingCommandExecutor();
    List<PlayerConfig> playerConfigs =
        List.of(
            new PlayerConfig(playerInfos.get(0), playerColors[0], recordingExecutor),
            new PlayerConfig(playerInfos.get(1), playerColors[1]));
    world = new World(worldParams, landscape, playerConfigs);

    player = world.getPlayers().getFirst();
  }

  @Test
  void testAiCreationIsSideEffectFree() {
    int initialUnitCount = player.getUnits().size();
    int initialBuildingCount = player.getBuildingCountContainer().getNumSupplies();

    new AdvancedAI(player, Difficulty.NORMAL);

    assertEquals(
        initialUnitCount, player.getUnits().size(), "Instantiating AI controller must not alter player unit count");
    assertEquals(
        initialBuildingCount,
        player.getBuildingCountContainer().getNumSupplies(),
        "Instantiating AI controller must not alter player building count");
  }

  @Test
  void testAiCreationDoesNotRegisterWithRealTimeAnimationManager() {
    new AdvancedAI(player, Difficulty.NORMAL);

    // Advance the world's real-time animation manager by 20 seconds.
    // Because the AI was NOT automatically registered, no decision cycle runs and no commands are dispatched.
    world.getAnimationManagerRealTime().runAnimations(20.0f);
    assertTrue(
        recordingExecutor.commands.isEmpty(),
        "AI should not be triggered by real-time animation manager when not registered");
  }

  @Test
  void testManTowersDispatchesThroughCommandExecutor() {
    AdvancedAI ai = new AdvancedAI(player, Difficulty.NORMAL);

    // Spawn a tower and an idle warrior for the AI player
    Building tower = new Building(player, player.getTribeInfo().getBuildingTemplate(BuildingType.TOWER), 10, 10);
    tower.place();
    tower.repair(1000);

    new Unit(player, 10, 10, null, player.getTribeInfo().getUnitTemplate(UnitType.WARRIOR_ROCK));

    ai.manTowers(1);

    assertTrue(
        recordingExecutor.commands.stream()
            .anyMatch(c -> c instanceof PlayerCommand.SetTarget st && st.action() == Action.DEFAULT),
        "manTowers should dispatch order through SetTarget");
  }

  @Test
  void testAttackLandscapeDispatchesThroughCommandExecutor() {
    Unit warrior = new Unit(player, 15, 15, null, player.getTribeInfo().getUnitTemplate(UnitType.WARRIOR_ROCK));
    Target target = java.util.Objects.requireNonNull(world.getUnitGrid().findGridTarget(15, 15, false));

    int ordered = AI.attackLandscape(player, target, 1);
    assertEquals(1, ordered);
    assertTrue(
        recordingExecutor.commands.stream()
            .anyMatch(c -> c instanceof PlayerCommand.SetLandscapeTarget lt && lt.action() == Action.ATTACK),
        "attackLandscape should dispatch through SetLandscapeTarget");
  }

  @Test
  void testVikingChieftainMagicDispatchesThroughCommandExecutor() {
    Unit chieftain = new Unit(player, 12, 12, null, player.getTribeInfo().getUnitTemplate(UnitType.CHIEFTAIN));
    chieftain.maxMagicEnergy(MagicType.STUN);

    // Spawn 5 enemy units close to the chieftain to meet NUM_UNITS_FOR_STUN threshold
    Player enemy = world.getPlayers().get(1);
    for (int i = 0; i < 5; i++) {
      new Unit(enemy, 12, 12, null, enemy.getTribeInfo().getUnitTemplate(UnitType.PEON));
    }

    ChieftainAI chieftainAI = new VikingChieftainAI();
    chieftainAI.decide(chieftain, recordingExecutor::execute);

    assertTrue(
        recordingExecutor.commands.stream()
            .anyMatch(c -> c instanceof PlayerCommand.DoMagic dm && dm.magic() == MagicType.STUN),
        "Chieftain magic should dispatch through DoMagic");
  }

  @Test
  void testNativeChieftainMagicDispatchesThroughCommandExecutor() {
    Player nativePlayer = world.getPlayers().get(1);
    Unit chieftain =
        new Unit(nativePlayer, 20, 20, null, nativePlayer.getTribeInfo().getUnitTemplate(UnitType.CHIEFTAIN));
    chieftain.maxMagicEnergy(MagicType.LIGHTNING_CLOUD);

    // Spawn 2 enemy units close to meet NUM_UNITS_FOR_LIGHTNING
    for (int i = 0; i < 2; i++) {
      new Unit(player, 20, 20, null, player.getTribeInfo().getUnitTemplate(UnitType.PEON));
    }

    ChieftainAI chieftainAI = new NativeChieftainAI();
    chieftainAI.decide(chieftain, recordingExecutor::execute);

    assertTrue(
        recordingExecutor.commands.stream()
            .anyMatch(c -> c instanceof PlayerCommand.DoMagic dm && dm.magic() == MagicType.LIGHTNING_CLOUD),
        "Native chieftain magic should dispatch through DoMagic");
  }

  @Test
  void testChieftainAiForTribe() {
    assertInstanceOf(VikingChieftainAI.class, ChieftainAI.forTribe(Tribe.VIKINGS));
    assertInstanceOf(NativeChieftainAI.class, ChieftainAI.forTribe(Tribe.NATIVES));
    assertSame(ChieftainAI.forTribe(Tribe.VIKINGS), ChieftainAI.forTribe(Tribe.VIKINGS));
    assertSame(ChieftainAI.forTribe(Tribe.NATIVES), ChieftainAI.forTribe(Tribe.NATIVES));
  }

  @Test
  void testPassiveAiWanderDispatchesThroughSetLandscapeTarget() {
    PassiveAI ai = new PassiveAI(player, true);
    new Unit(player, 10, 10, null, player.getTribeInfo().getUnitTemplate(UnitType.PEON));

    // Advance ticks until random decision triggers wandering (decision cycle is every ~2-4s with 20% probability)
    for (int i = 0; i < 2000 && recordingExecutor.commands.isEmpty(); i++) {
      ai.tick();
    }

    assertTrue(
        recordingExecutor.commands.stream().anyMatch(c -> c instanceof PlayerCommand.SetLandscapeTarget),
        "PassiveAI with walk_around=true should dispatch roaming target through SetLandscapeTarget");
    assertFalse(
        recordingExecutor.commands.stream().anyMatch(c -> c instanceof PlayerCommand.SetTarget),
        "PassiveAI roaming must not dispatch unregistered coordinates through SetTarget");
  }

  @Test
  void testPlayerCommandExecutorBindingIsSingleShot() {
    Player defaultPlayer = world.getPlayers().get(1);
    assertNotNull(defaultPlayer.getCommandDispatcher());

    RecordingCommandExecutor bound = new RecordingCommandExecutor();
    defaultPlayer.bindCommandExecutor(bound);
    defaultPlayer.setPreferredGamespeed(GameSpeed.NORMAL);
    assertTrue(bound.commands.contains(new PlayerCommand.SetPreferredGamespeed(GameSpeed.NORMAL)));
    assertThrows(IllegalStateException.class, () -> defaultPlayer.bindCommandExecutor(new RecordingCommandExecutor()));

    RecordingCommandExecutor custom = new RecordingCommandExecutor();
    Player customPlayer =
        new Player(world, new PlayerConfig(defaultPlayer.getPlayerInfo(), defaultPlayer.getColor(), custom));
    customPlayer.setPreferredGamespeed(GameSpeed.FAST);
    assertTrue(custom.commands.contains(new PlayerCommand.SetPreferredGamespeed(GameSpeed.FAST)));
    assertThrows(IllegalStateException.class, () -> customPlayer.bindCommandExecutor(new RecordingCommandExecutor()));
  }

  @Test
  void testReclassifyWithArmoryDispatchesWeaponsThroughCommandExecutor() {
    AdvancedAI ai = new AdvancedAI(player, Difficulty.NORMAL);

    Building armory = new Building(player, player.getTribeInfo().getBuildingTemplate(BuildingType.ARMORY), 10, 10);
    armory.place();
    armory.repair(1000);

    recordingExecutor.commands.clear();
    ai.manTowers(0);

    assertTrue(
        recordingExecutor.commands.stream()
            .anyMatch(c -> c instanceof PlayerCommand.BuildWeapons bw && bw.tier() == WeaponTier.ROCK && bw.infinite()),
        "reclassify should dispatch rock weapon orders through BuildWeapons");
    assertTrue(
        recordingExecutor.commands.stream()
            .anyMatch(c -> c instanceof PlayerCommand.BuildWeapons bw && bw.tier() == WeaponTier.IRON && bw.infinite()),
        "reclassify should dispatch iron weapon orders through BuildWeapons");
    assertTrue(
        recordingExecutor.commands.stream()
            .anyMatch(
                c -> c instanceof PlayerCommand.BuildWeapons bw && bw.tier() == WeaponTier.RUBBER && bw.infinite()),
        "reclassify should dispatch rubber weapon orders through BuildWeapons");
  }
}
