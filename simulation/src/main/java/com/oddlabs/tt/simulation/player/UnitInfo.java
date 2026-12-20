package com.oddlabs.tt.simulation.player;

/// Starting unit and building configuration for a player.
public record UnitInfo(
    boolean hasQuarters,
    boolean hasArmory,
    int numTowers,
    boolean hasChieftain,
    int numPeons,
    int numRockWarriors,
    int numIronWarriors,
    int numRubberWarriors) {}
