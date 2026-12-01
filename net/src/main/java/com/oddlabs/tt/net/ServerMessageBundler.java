package com.oddlabs.tt.net;

import com.oddlabs.tt.base.model.GameSpeed;
import com.oddlabs.tt.base.model.MapSize;
import com.oddlabs.tt.base.model.Terrain;
import com.oddlabs.tt.base.util.Utils;
import java.util.ResourceBundle;

public final class ServerMessageBundler {
  private static final ResourceBundle bundle = ResourceBundle.getBundle(ServerMessageBundler.class.getName());

  private static String i18n(String key, Object... args) {
    return Utils.getBundleString(bundle, key, args);
  }

  public static String getSizeString(MapSize size) {
    return i18n(
        switch (size) {
          case SMALL -> "size_small";
          case MEDIUM -> "size_medium";
          case LARGE -> "size_large";
        });
  }

  public static String getTerrainTypeString(Terrain terrain) {
    return i18n(
        switch (terrain) {
          case NATIVE -> "terrain_type_native";
          case VIKING -> "terrain_type_viking";
        });
  }

  public static String getRatedString(boolean rated) {
    return i18n(rated ? "rated_yes" : "rated_no");
  }

  public static String getGamespeedString(GameSpeed gamespeed) {
    return i18n(
        switch (gamespeed) {
          case PAUSE -> "gamespeed_pause";
          case SLOW -> "gamespeed_slow";
          case NORMAL -> "gamespeed_normal";
          case FAST -> "gamespeed_fast";
          case LUDICROUS -> "gamespeed_ludicrous";
        });
  }

  public static String getHillsString(int index) {
    return (10 * index) + "%";
  }

  public static String getTreesString(int index) {
    return (10 * index) + "%";
  }

  public static String getSuppliesString(int index) {
    return (10 * index) + "%";
  }

  private ServerMessageBundler() {}
}
