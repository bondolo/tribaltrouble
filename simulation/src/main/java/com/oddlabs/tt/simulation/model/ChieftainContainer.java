package com.oddlabs.tt.simulation.model;

/// Manages chieftain training state and progress inside a quarters building.
public final class ChieftainContainer {
  private final Building building;
  private final Runnable onResetReproduction;
  private final float progressAmount;

  private boolean training = false;
  private float progress = 0f;

  public ChieftainContainer(Building building, Runnable onResetReproduction) {
    this.building = building;
    this.onResetReproduction = onResetReproduction;
    this.progressAmount = building.getBuildingRules().chieftainProgressPerTick();
  }

  public float getBuildProgress() {
    return progress;
  }

  public void startTraining() {
    training = true;
    onResetReproduction.run();
  }

  public void stopTraining() {
    training = false;
    progress = 0f;
    onResetReproduction.run();
  }

  public boolean isTraining() {
    return training;
  }

  public void progress() {
    progress += progressAmount;
    if (progress >= 1f) {
      building.deployChieftain();
    }
  }
}
