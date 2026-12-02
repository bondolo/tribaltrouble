package com.oddlabs.tt.engine.settings;

import com.oddlabs.tt.base.global.PropertiesSerializer;
import com.oddlabs.tt.base.global.SettingsRegistry;
import java.util.Properties;

/// Graphics detail and visual quality settings.
public final class GraphicsSettings implements PropertiesSerializer {
  public static GraphicsSettings from(SettingsRegistry settings) {
    return settings.get(GraphicsSettings.class);
  }

  @Override
  public void saveToProperties(Properties props) {}

  @Override
  public void loadFromProperties(Properties props) {}
}
