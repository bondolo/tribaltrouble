package com.oddlabs.tt.client.render;

import com.oddlabs.tt.simulation.model.Model;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.function.Function;

/// Tracks active and detached {@link VisualModel} instances keyed by simulation {@link Model}.
final class VisualModelRegistry implements AutoCloseable {
  private final Function<Model, VisualModel> factory;
  private final IdentityHashMap<Model, VisualModel> activeVisualModels = new IdentityHashMap<>();
  private final Deque<VisualModel> detachedVisualModels = new ArrayDeque<>();

  VisualModelRegistry(Function<Model, VisualModel> factory) {
    this.factory = factory;
  }

  VisualModel getOrCreate(Model model) {
    return activeVisualModels.computeIfAbsent(model, factory);
  }

  void detachOrClose(Model model) {
    VisualModel vm = activeVisualModels.remove(model);
    if (vm != null) {
      if (!vm.isExpired()) {
        detachedVisualModels.add(vm);
      } else {
        vm.close();
      }
    }
  }

  void update(float dt) {
    activeVisualModels.values().forEach(vm -> vm.update(dt));
    detachedVisualModels.forEach(vm -> vm.update(dt));
    detachedVisualModels.removeIf(vm -> {
      if (vm.isExpired()) {
        vm.close();
        return true;
      }
      return false;
    });
  }

  Collection<VisualModel> activeModels() {
    return activeVisualModels.values();
  }

  Collection<VisualModel> detachedModels() {
    return detachedVisualModels;
  }

  @Override
  public void close() {
    activeVisualModels.values().forEach(VisualModel::close);
    activeVisualModels.clear();
    detachedVisualModels.forEach(VisualModel::close);
    detachedVisualModels.clear();
  }
}
