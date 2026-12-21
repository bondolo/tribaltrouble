package com.oddlabs.tt.client.gui;

import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.tt.base.util.Utils;
import com.oddlabs.tt.simulation.model.SupplyType;
import com.oddlabs.tt.simulation.model.Template;
import java.util.ResourceBundle;

/// Resolves localized display names for tribes, buildings, units, and supplies from `EntityNames*.properties`.
public final class EntityNames {
  private static final ResourceBundle BUNDLE = ResourceBundle.getBundle(EntityNames.class.getName());

  private EntityNames() {}

  /// Returns the localized display name for `tribe`.
  public static String getName(Tribe tribe) {
    return switch (tribe) {
      case NATIVES -> getByKey("natives");
      case VIKINGS -> getByKey("vikings");
    };
  }

  /// Returns the localized display name for `template`.
  public static String getName(Template template) {
    return getByKey(template.getNameKey());
  }

  /// Returns the localized display name for `supplyType`.
  public static String getName(SupplyType supplyType) {
    return switch (supplyType) {
      case WOOD -> getByKey("wood");
      case ROCK -> getByKey("rock");
      case IRON -> getByKey("iron");
      case RUBBER -> getByKey("rubber");
    };
  }

  private static String getByKey(String nameKey) {
    return Utils.getBundleString(BUNDLE, nameKey);
  }
}
