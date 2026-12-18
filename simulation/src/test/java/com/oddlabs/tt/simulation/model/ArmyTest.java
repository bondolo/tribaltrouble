package com.oddlabs.tt.simulation.model;

import static com.oddlabs.tt.simulation.model.Ability.ATTACK;
import static com.oddlabs.tt.simulation.model.Ability.BUILD;
import static com.oddlabs.tt.simulation.model.Ability.MAGIC;
import static com.oddlabs.tt.simulation.model.Ability.THROW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.simulation.landscape.TestWorlds;
import com.oddlabs.tt.simulation.landscape.World;
import com.oddlabs.tt.simulation.player.Player;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/// Tests filtering and ability detection on {@link Army}.
class ArmyTest {

  private Player player;

  @BeforeEach
  void setUp() {
    World world = TestWorlds.flatTwoPlayer(32);
    player = world.getPlayers().getFirst();
  }

  @Test
  void testEmptyArmy() {
    Army army = new Army();
    assertEquals(0, army.size());
    assertTrue(army.isEmpty());
    assertFalse(army.containsAbility(BUILD));
    assertFalse(army.containsAbility(ATTACK));

    List<Selectable<?>> filtered = army.filter(BUILD);
    assertEquals(0, filtered.size());
    assertTrue(filtered.isEmpty());
    assertSame(filtered, army.filter(ATTACK), "Empty filter should return shared empty list");
  }

  @Test
  void testFilteringAndAbilityChecks() {
    Army army = new Army();

    Unit peon = new Unit(player, 10, 10, null, player.getTribeInfo().getUnitTemplate(UnitType.PEON));
    Unit warrior = new Unit(player, 11, 11, null, player.getTribeInfo().getUnitTemplate(UnitType.WARRIOR_ROCK));

    army.add(peon);
    army.add(warrior);

    assertEquals(2, army.size());
    assertFalse(army.isEmpty());
    assertTrue(army.contains(peon));
    assertTrue(army.contains(warrior));

    assertTrue(army.containsAbility(BUILD));
    assertTrue(army.containsAbility(ATTACK));
    assertFalse(army.containsAbility(MAGIC));

    List<Selectable<?>> builders = army.filter(BUILD);
    assertEquals(1, builders.size());
    assertSame(peon, builders.getFirst());

    List<Selectable<?>> throwers = army.filter(THROW);
    assertEquals(1, throwers.size());
    assertSame(warrior, throwers.getFirst());

    List<Selectable<?>> attackers = army.filter(ATTACK);
    assertEquals(2, attackers.size());

    assertEquals(2, army.getSet().size());

    List<Selectable<?>> magic = army.filter(MAGIC);
    assertEquals(0, magic.size());
    assertTrue(magic.isEmpty());
  }

  @Test
  void testEncapsulationAndIteration() {
    Army army = new Army();
    Unit peon = new Unit(player, 10, 10, null, player.getTribeInfo().getUnitTemplate(UnitType.PEON));
    Unit warrior = new Unit(player, 11, 11, null, player.getTribeInfo().getUnitTemplate(UnitType.WARRIOR_ROCK));
    army.addAll(List.of(peon, warrior));

    List<Selectable<?>> iterated = new ArrayList<>();
    for (Selectable<?> s : army) {
      iterated.add(s);
    }
    assertEquals(List.of(peon, warrior), iterated);
    assertEquals(2, army.stream().count());

    assertThrows(UnsupportedOperationException.class, () -> army.getSet().add(peon));
    assertThrows(UnsupportedOperationException.class, () -> army.filter(BUILD).add(peon));
  }
}
