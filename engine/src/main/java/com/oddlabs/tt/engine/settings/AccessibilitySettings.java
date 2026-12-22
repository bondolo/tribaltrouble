package com.oddlabs.tt.engine.settings;

import static com.oddlabs.tt.base.global.SettingsHelper.getBoolean;
import static com.oddlabs.tt.base.global.SettingsHelper.getFloat;
import static com.oddlabs.tt.base.global.SettingsHelper.getInt;
import static com.oddlabs.tt.base.global.SettingsHelper.setProperty;

import com.oddlabs.tt.base.global.PropertiesSerializer;
import com.oddlabs.tt.base.global.SettingsRegistry;
import com.oddlabs.util.Color;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/// Visual accessibility, colour vision deficiency corrections, and player colour settings.
public final class AccessibilitySettings implements PropertiesSerializer {
  public static AccessibilitySettings from(SettingsRegistry settings) {
    return settings.get(AccessibilitySettings.class);
  }

  /// Colour vision deficiency (CVD) correction modes.
  public enum CVDMode {
    NONE(0),
    PROTANOPIA(1),
    DEUTERANOPIA(2),
    TRITANOPIA(3);

    private final int value;

    CVDMode(int value) {
      this.value = value;
    }

    public int getValue() {
      return value;
    }

    /// Resolves a serialized integer mode code, falling back to [#NONE] for unknown values.
    public static CVDMode fromValue(int value) {
      for (CVDMode mode : values()) {
        if (mode.value == value) {
          return mode;
        }
      }
      return NONE;
    }
  }

  private static final Logger logger = Logger.getLogger(AccessibilitySettings.class.getName());

  private static final float MIN_CVD_INTENSITY = 0.0f;
  private static final float MAX_CVD_INTENSITY = 1.0f;

  private static final CVDMode DEFAULT_CVD_MODE = CVDMode.NONE;
  private static final float DEFAULT_CVD_INTENSITY = 1.0f;
  private static final boolean DEFAULT_HIGH_CONTRAST = false;
  private static final float DEFAULT_CONTRAST_INTENSITY = 0.5f;
  private static final boolean DEFAULT_INVERT_COLOURS = false;
  private static final float DEFAULT_CONTRAST_BRIGHTNESS = 0.0f;
  private static final float DEFAULT_CONTRAST_CLARITY = 0.0f;
  private static final boolean DEFAULT_TEAM_STENCIL = false;
  private static final boolean DEFAULT_SOUND_EMOJIS = true;

  static final List<Color.Standard> DEFAULT_PLAYER_COLOURS =
      List.of(
          new Color.Standard(0xFFFFBF00), /* Orange */
          new Color.Standard(0xFF007FFF), /* Royal Blue */
          new Color.Standard(0xFFFF0040), /* Red */
          new Color.Standard(0xFF00FFBF), /* Teal */
          new Color.Standard(0xFFBF00FF), /* Purple */
          new Color.Standard(0xFFBFFF00) /* Lime */);

  public CVDMode cvd_mode = DEFAULT_CVD_MODE;
  public float cvd_intensity = DEFAULT_CVD_INTENSITY;
  public boolean high_contrast = DEFAULT_HIGH_CONTRAST;
  public float contrast_intensity = DEFAULT_CONTRAST_INTENSITY;
  public boolean invert_colours = DEFAULT_INVERT_COLOURS;
  public float contrast_brightness = DEFAULT_CONTRAST_BRIGHTNESS;
  public float contrast_clarity = DEFAULT_CONTRAST_CLARITY;
  public boolean team_stencil = DEFAULT_TEAM_STENCIL;
  public boolean sound_emojis = DEFAULT_SOUND_EMOJIS;

  private final Color.Standard[] player_colours = DEFAULT_PLAYER_COLOURS.toArray(Color.Standard[]::new);

  private final Color.Linear[] linear_player_colours =
      Arrays.stream(player_colours).map(Color.Linear::new).toArray(Color.Linear[]::new);

  /// Returns the number of configured player colour slots.
  public int getPlayerColourCount() {
    return player_colours.length;
  }

  /// Returns the sRGB player colour for the given non-negative player slot, wrapping around the palette.
  public Color.Standard getPlayerColour(int slot) {
    if (slot < 0) {
      throw new IllegalArgumentException("slot must be non-negative: " + slot);
    }
    return player_colours[slot % player_colours.length];
  }

  /// Returns the linear player colour for the given non-negative player slot, wrapping around the palette.
  public Color.Linear getLinearPlayerColour(int slot) {
    if (slot < 0) {
      throw new IllegalArgumentException("slot must be non-negative: " + slot);
    }
    return linear_player_colours[slot % linear_player_colours.length];
  }

  /// Updates both sRGB and cached linear colours for the specified slot.
  public void setPlayerColour(int index, Color.Standard colour) {
    Objects.checkIndex(index, player_colours.length);
    player_colours[index] = colour;
    linear_player_colours[index] = new Color.Linear(colour);
  }

  /// Restores the default colour for the specified slot.
  public void resetPlayerColour(int index) {
    Objects.checkIndex(index, player_colours.length);
    setPlayerColour(index, DEFAULT_PLAYER_COLOURS.get(index));
  }

  @Override
  public void saveToProperties(Properties props) {
    setProperty(props, "cvd_mode", cvd_mode.getValue(), DEFAULT_CVD_MODE.getValue());
    setProperty(props, "cvd_intensity", cvd_intensity, DEFAULT_CVD_INTENSITY);
    setProperty(props, "high_contrast", high_contrast, DEFAULT_HIGH_CONTRAST);
    setProperty(props, "contrast_intensity", contrast_intensity, DEFAULT_CONTRAST_INTENSITY);
    setProperty(props, "invert_colours", invert_colours, DEFAULT_INVERT_COLOURS);
    setProperty(props, "contrast_brightness", contrast_brightness, DEFAULT_CONTRAST_BRIGHTNESS);
    setProperty(props, "contrast_clarity", contrast_clarity, DEFAULT_CONTRAST_CLARITY);
    setProperty(props, "team_stencil", team_stencil, DEFAULT_TEAM_STENCIL);
    setProperty(props, "sound_emojis", sound_emojis, DEFAULT_SOUND_EMOJIS);
    setColoursProperty(props, "team_colours", player_colours, DEFAULT_PLAYER_COLOURS);
  }

  @Override
  public void loadFromProperties(Properties props) {
    cvd_mode = CVDMode.fromValue(getInt(props, "cvd_mode", cvd_mode.getValue()));
    float loadedCvdIntensity = getFloat(props, "cvd_intensity", cvd_intensity);
    cvd_intensity =
        Float.isFinite(loadedCvdIntensity)
            ? Math.clamp(loadedCvdIntensity, MIN_CVD_INTENSITY, MAX_CVD_INTENSITY)
            : DEFAULT_CVD_INTENSITY;
    high_contrast = getBoolean(props, "high_contrast", high_contrast);
    contrast_intensity = getFloat(props, "contrast_intensity", contrast_intensity);
    invert_colours = getBoolean(props, "invert_colours", invert_colours);
    contrast_brightness = getFloat(props, "contrast_brightness", contrast_brightness);
    contrast_clarity = getFloat(props, "contrast_clarity", contrast_clarity);
    team_stencil = getBoolean(props, "team_stencil", team_stencil);
    sound_emojis = getBoolean(props, "sound_emojis", sound_emojis);
    Color.Standard[] loadedColours = getColours(props, "team_colours", player_colours);
    for (int i = 0; i < player_colours.length; i++) {
      setPlayerColour(i, loadedColours[i]);
    }
  }

  private static void setColoursProperty(
      Properties props, String key, Color.Standard[] value, List<Color.Standard> defaultValue) {
    if (!Arrays.asList(value).equals(defaultValue)) {
      String colors =
          Arrays.stream(value)
              .mapToInt(Color.Standard::toInt)
              .mapToObj(Integer::toHexString)
              .collect(Collectors.joining(","));
      props.setProperty(key, colors);
    } else {
      props.remove(key);
    }
  }

  private static Color.Standard[] getColours(Properties props, String key, Color.Standard[] defaultValue) {
    String value = props.getProperty(key);
    if (value == null) {
      return defaultValue;
    }
    try {
      String[] hexStrings = value.split(",");
      Color.Standard[] result = new Color.Standard[DEFAULT_PLAYER_COLOURS.size()];
      Arrays.setAll(
          result,
          i -> {
            if (i < hexStrings.length) {
              try {
                int argb = (int) Long.parseLong(hexStrings[i], 16);
                return new Color.Standard(argb);
              } catch (NumberFormatException _) {
                // ignore invalid color constants
              }
            }
            return DEFAULT_PLAYER_COLOURS.get(i);
          });
      return result;
    } catch (Exception e) {
      logger.warning(
          "WARNING: Invalid value for setting '" + key + "': '" + value + "'. Using default value. Error: " + e);
      return defaultValue;
    }
  }
}
