package com.oddlabs.tt.client.render;

import com.oddlabs.tt.simulation.model.Selectable;

/// Base visual model for selectable entities providing visit dispatch.
abstract sealed class SelectableVisualModel<S extends Selectable<?>> extends AbstractVisualModel
    permits UnitVisualModel, BuildingVisualModel {

  protected final S selectable;

  SelectableVisualModel(S selectable) {
    super(selectable);
    this.selectable = selectable;
  }

  float getVisualOffsetZ() {
    return selectable.getOffsetZ();
  }

  @Override
  public void visit(RenderState rs) {
    rs.visitSelectable(selectable);
  }
}
