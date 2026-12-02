package com.oddlabs.tt.gui;

import com.oddlabs.tt.base.global.PropertiesSerializer;
import com.oddlabs.tt.base.global.SettingsHelper;
import com.oddlabs.tt.base.global.SettingsRegistry;
import java.util.Properties;

/// User interface language and locale preferences.
public final class LocaleSettings implements PropertiesSerializer {
  public static LocaleSettings from(SettingsRegistry settings) {
    return settings.get(LocaleSettings.class);
  }

  public String language = "default";

  @Override
  public void saveToProperties(Properties props) {
    LocaleSettings defaults = new LocaleSettings();
    SettingsHelper.setProperty(props, "language", language, defaults.language);
  }

  @Override
  public void loadFromProperties(Properties props) {
    language = props.getProperty("language", language);
  }
}
