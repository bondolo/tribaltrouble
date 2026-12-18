package com.oddlabs.tt.simulation.landscape;

import com.oddlabs.tt.base.geom.BoundsProvider;

/// Provides access to physical bounds of landscape elements (rocks, iron, chickens, trees) for collision and bounding
/// box calculations in the simulation.
public interface LandscapeBoundsProvider {
  BoundsProvider getRockBounds();

  BoundsProvider getIronBounds();

  BoundsProvider getChickenBounds();

  BoundsProvider getTreeBounds(AbstractTreeGroup.TreeType type);
}
