package com.oddlabs.tt.engine.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.engine.settings.AccessibilitySettings.CVDMode;
import com.oddlabs.util.Color;
import java.util.Properties;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies defaults, serialization, colour accessors, and CVD mode resolution in {@link AccessibilitySettings}.
@NullMarked
final class AccessibilitySettingsTest {

  @Test
  void testDefaultValues() {
    AccessibilitySettings settings = new AccessibilitySettings();
    assertEquals(CVDMode.NONE, settings.cvd_mode);
    assertEquals(1.0f, settings.cvd_intensity, 0.001f);
    assertFalse(settings.high_contrast);
    assertEquals(0.5f, settings.contrast_intensity, 0.001f);
    assertFalse(settings.invert_colours);
    assertTrue(settings.sound_emojis);
    assertEquals(AccessibilitySettings.DEFAULT_PLAYER_COLOURS.size(), settings.getPlayerColourCount());
    assertEquals(AccessibilitySettings.DEFAULT_PLAYER_COLOURS.getFirst(), settings.getPlayerColour(0));
    assertEquals(
        new Color.Linear(AccessibilitySettings.DEFAULT_PLAYER_COLOURS.getFirst()), settings.getLinearPlayerColour(0));
  }

  @Test
  void testSaveAndLoadProperties() {
    AccessibilitySettings settings = new AccessibilitySettings();
    settings.cvd_mode = CVDMode.DEUTERANOPIA;
    settings.cvd_intensity = 0.8f;
    settings.high_contrast = true;
    settings.contrast_intensity = 0.75f;
    settings.invert_colours = true;
    settings.team_stencil = true;
    settings.sound_emojis = false;
    settings.setPlayerColour(0, new Color.Standard(0xFF_11_22_33));

    Properties props = new Properties();
    settings.saveToProperties(props);
    assertEquals(Integer.toString(CVDMode.DEUTERANOPIA.getValue()), props.getProperty("cvd_mode"));

    AccessibilitySettings loaded = new AccessibilitySettings();
    loaded.loadFromProperties(props);

    assertEquals(CVDMode.DEUTERANOPIA, loaded.cvd_mode);
    assertEquals(0.8f, loaded.cvd_intensity, 0.001f);
    assertTrue(loaded.high_contrast);
    assertEquals(0.75f, loaded.contrast_intensity, 0.001f);
    assertTrue(loaded.invert_colours);
    assertTrue(loaded.team_stencil);
    assertFalse(loaded.sound_emojis);
    assertEquals(0xFF_11_22_33, loaded.getPlayerColour(0).toInt());
    assertEquals(Color.toLinear(loaded.getPlayerColour(0).r()), loaded.getLinearPlayerColour(0).r(), 0.001f);
  }

  @Test
  void testSetAndResetPlayerColourSyncLinearAndPropertyState() {
    AccessibilitySettings settings = new AccessibilitySettings();
    Color.Standard customColor = new Color.Standard(0xFF_44_55_66);
    settings.setPlayerColour(1, customColor);

    assertEquals(customColor.toInt(), settings.getPlayerColour(1).toInt());
    assertEquals(new Color.Linear(customColor), settings.getLinearPlayerColour(1));

    Properties props = new Properties();
    settings.saveToProperties(props);
    assertTrue(props.containsKey("team_colours"));

    settings.resetPlayerColour(1);
    Color.Standard expectedDefault = AccessibilitySettings.DEFAULT_PLAYER_COLOURS.get(1);
    assertEquals(expectedDefault, settings.getPlayerColour(1));
    assertEquals(new Color.Linear(expectedDefault), settings.getLinearPlayerColour(1));

    settings.saveToProperties(props);
    assertNull(props.getProperty("team_colours"));
  }

  @Test
  void testSlotWraparoundAndBoundsChecks() {
    AccessibilitySettings settings = new AccessibilitySettings();
    int count = settings.getPlayerColourCount();

    assertEquals(settings.getPlayerColour(1), settings.getPlayerColour(count + 1));
    assertEquals(settings.getLinearPlayerColour(2), settings.getLinearPlayerColour(count + 2));

    assertThrows(IllegalArgumentException.class, () -> settings.getPlayerColour(-1));
    assertThrows(IllegalArgumentException.class, () -> settings.getLinearPlayerColour(-1));
    assertThrows(IndexOutOfBoundsException.class, () -> settings.setPlayerColour(-1, Color.Standard.WHITE));
    assertThrows(IndexOutOfBoundsException.class, () -> settings.setPlayerColour(count, Color.Standard.WHITE));
    assertThrows(IndexOutOfBoundsException.class, () -> settings.resetPlayerColour(count));
  }

  @Test
  void testCvdModeSerializationFallsBackSafelyForUnknownValues() {
    assertEquals(CVDMode.PROTANOPIA, CVDMode.fromValue(1));
    assertEquals(CVDMode.TRITANOPIA, CVDMode.fromValue(3));
    assertEquals(CVDMode.NONE, CVDMode.fromValue(-1));
    assertEquals(CVDMode.NONE, CVDMode.fromValue(99));

    Properties props = new Properties();
    props.setProperty("cvd_mode", "42");
    AccessibilitySettings loaded = new AccessibilitySettings();
    loaded.cvd_mode = CVDMode.PROTANOPIA;
    loaded.loadFromProperties(props);

    assertEquals(CVDMode.NONE, loaded.cvd_mode);
  }

  @Test
  void testCvdIntensityClampedOnLoad() {
    AccessibilitySettings settings = new AccessibilitySettings();
    Properties props = new Properties();

    props.setProperty("cvd_intensity", "2.0");
    settings.loadFromProperties(props);
    assertEquals(1.0f, settings.cvd_intensity, 0.0001f);

    props.setProperty("cvd_intensity", "1.5");
    settings.loadFromProperties(props);
    assertEquals(1.0f, settings.cvd_intensity, 0.0001f);

    props.setProperty("cvd_intensity", "-0.5");
    settings.loadFromProperties(props);
    assertEquals(0.0f, settings.cvd_intensity, 0.0001f);

    props.setProperty("cvd_intensity", "0.35");
    settings.loadFromProperties(props);
    assertEquals(0.35f, settings.cvd_intensity, 0.0001f);

    props.setProperty("cvd_intensity", "NaN");
    settings.loadFromProperties(props);
    assertEquals(1.0f, settings.cvd_intensity, 0.0001f);

    settings.cvd_intensity = 0.2f;
    props.setProperty("cvd_intensity", "Infinity");
    settings.loadFromProperties(props);
    assertEquals(1.0f, settings.cvd_intensity, 0.0001f);
  }
}
