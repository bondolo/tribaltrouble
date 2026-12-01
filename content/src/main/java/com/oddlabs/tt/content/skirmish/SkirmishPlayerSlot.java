package com.oddlabs.tt.content.skirmish;

import com.oddlabs.tt.base.model.AIDifficulty;
import com.oddlabs.tt.base.model.Tribe;

/// Represents a player slot configuration in a skirmish scenario match.
public record SkirmishPlayerSlot(int slotIndex, boolean isHuman, Tribe tribe, int team, AIDifficulty aiDifficulty) {}
