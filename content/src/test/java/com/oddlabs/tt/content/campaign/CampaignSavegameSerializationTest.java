package com.oddlabs.tt.content.campaign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.oddlabs.tt.base.model.Difficulty;
import com.oddlabs.tt.base.model.Tribe;
import com.oddlabs.util.DeterministicSerializerLoopbackInterface;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/// Verifies legacy Java-serialized campaign savegame round-tripping, class-alias migration, and corrupt-file handling.
@NullMarked
final class CampaignSavegameSerializationTest {

  private static final String CURRENT_CLASS = CampaignState.class.getName();

  private static CampaignState createSampleState() {
    CampaignState state =
        new CampaignState(
            new int[] {
              CampaignState.ISLAND_COMPLETED, CampaignState.ISLAND_AVAILABLE, CampaignState.ISLAND_HIDDEN
            });
    state.setName("Valhalla Run");
    state.setDate(1_700_000_123_456L);
    state.setTribe(Tribe.VIKINGS);
    state.setDifficulty(Difficulty.HARD);
    state.setCurrentIsland(0);
    state.setCurrentIsland(1);
    state.setNumPeons(14);
    state.setNumRockWarriors(6);
    state.setNumIronWarriors(4);
    state.setNumRubberWarriors(2);
    state.setHasRubberWeapons(true);
    state.setHasMagic0(true);
    state.setHasMagic1(true);
    return state;
  }

  private static void assertMatchesSample(CampaignState actual) {
    assertEquals("Valhalla Run", actual.getName());
    assertEquals(1_700_000_123_456L, actual.getDate());
    assertEquals(Tribe.VIKINGS, actual.getTribe());
    assertEquals(Difficulty.HARD, actual.getDifficulty());
    assertEquals(CampaignState.ISLAND_COMPLETED, actual.getIslandState(0));
    assertEquals(CampaignState.ISLAND_AVAILABLE, actual.getIslandState(1));
    assertEquals(CampaignState.ISLAND_HIDDEN, actual.getIslandState(2));
    assertEquals(1, actual.getCurrentIsland());
    assertEquals(0, actual.getPrevIsland());
    assertEquals(14, actual.getNumPeons());
    assertEquals(6, actual.getNumRockWarriors());
    assertEquals(4, actual.getNumIronWarriors());
    assertEquals(2, actual.getNumRubberWarriors());
    assertTrue(actual.hasRubberWeapons());
    assertTrue(actual.hasMagic0());
    assertTrue(actual.hasMagic1());
  }

  private static byte[] utfDescriptor(String value) {
    byte[] utf = value.getBytes(StandardCharsets.UTF_8);
    byte[] out = new byte[utf.length + 2];
    out[0] = (byte) ((utf.length >>> 8) & 0xFF);
    out[1] = (byte) (utf.length & 0xFF);
    System.arraycopy(utf, 0, out, 2, utf.length);
    return out;
  }

  private static byte[] replaceSequence(byte[] input, byte[] target, byte[] replacement, String label) {
    ByteArrayOutputStream out = new ByteArrayOutputStream(input.length + 32);
    int replacements = 0;
    int i = 0;
    while (i < input.length) {
      boolean match = i <= input.length - target.length;
      if (match) {
        for (int j = 0; j < target.length; j++) {
          if (input[i + j] != target[j]) {
            match = false;
            break;
          }
        }
      }
      if (match) {
        out.writeBytes(replacement);
        i += target.length;
        replacements++;
      } else {
        out.write(input[i]);
        i++;
      }
    }
    assertTrue(replacements > 0, "Expected to rewrite descriptor for " + label);
    return out.toByteArray();
  }

  private static byte[] rewriteClassAliases(byte[] serialized, String legacyClassName) {
    String currentArrayClass = "[L" + CURRENT_CLASS + ";";
    String legacyArrayClass = "[L" + legacyClassName + ";";
    byte[] rewritten =
        replaceSequence(
            serialized, utfDescriptor(currentArrayClass), utfDescriptor(legacyArrayClass), currentArrayClass);
    return replaceSequence(rewritten, utfDescriptor(CURRENT_CLASS), utfDescriptor(legacyClassName), CURRENT_CLASS);
  }

  @Test
  void saveAndLoadRoundTripPreservesAllCampaignStateFields(@TempDir Path tempDir) {
    CampaignState state = createSampleState();
    CampaignState[] states = new CampaignState[] {state};
    AtomicBoolean saved = new AtomicBoolean(false);

    LoadCampaignBox.saveSavegames(
        tempDir,
        states,
        new DeterministicSerializerLoopbackInterface<CampaignState[]>() {
          @Override
          public void saveSucceeded() {
            saved.set(true);
          }

          @Override
          public void failed(Throwable e) {
            throw new AssertionError("Save should succeed", e);
          }
        });
    assertTrue(saved.get());

    AtomicReference<CampaignState @Nullable []> loadedRef = new AtomicReference<>();
    LoadCampaignBox.loadSavegames(
        tempDir,
        new DeterministicSerializerLoopbackInterface<CampaignState[]>() {
          @Override
          public void loadSucceeded(CampaignState[] object) {
            loadedRef.set(object);
          }

          @Override
          public void failed(Throwable e) {
            throw new AssertionError("Load should succeed", e);
          }
        });

    CampaignState[] loaded = loadedRef.get();
    assertNotNull(loaded);
    assertEquals(1, loaded.length);
    assertMatchesSample(loaded[0]);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "com.oddlabs.tt.player.campaign.CampaignState",
        "com.oddlabs.tt.simulation.campaign.CampaignState"
      })
  void loadSavegamesMigratesLegacyClassAliases(String legacyClassName, @TempDir Path tempDir) throws IOException {
    CampaignState[] states = new CampaignState[] {createSampleState()};
    LoadCampaignBox.saveSavegames(
        tempDir,
        states,
        new DeterministicSerializerLoopbackInterface<CampaignState[]>() {
          @Override
          public void failed(Throwable e) {
            throw new AssertionError("Save should succeed", e);
          }
        });

    Path saveFile = tempDir.resolve(LoadCampaignBox.SAVEGAMES_FILE_NAME);
    byte[] rewritten = rewriteClassAliases(Files.readAllBytes(saveFile), legacyClassName);
    Files.write(saveFile, rewritten);

    AtomicReference<CampaignState @Nullable []> loadedRef = new AtomicReference<>();
    LoadCampaignBox.loadSavegames(
        tempDir,
        new DeterministicSerializerLoopbackInterface<CampaignState[]>() {
          @Override
          public void loadSucceeded(CampaignState[] object) {
            loadedRef.set(object);
          }

          @Override
          public void failed(Throwable e) {
            throw new AssertionError("Alias migration load should succeed for " + legacyClassName, e);
          }
        });

    CampaignState[] loaded = loadedRef.get();
    assertNotNull(loaded);
    assertEquals(1, loaded.length);
    assertMatchesSample(loaded[0]);
  }

  @Test
  void loadCorruptSavegameFileInvokesFailedCallback(@TempDir Path tempDir) throws IOException {
    Path saveFile = tempDir.resolve(LoadCampaignBox.SAVEGAMES_FILE_NAME);
    Files.write(saveFile, new byte[] {0x01, 0x02, 0x03, 0x04});

    AtomicBoolean succeeded = new AtomicBoolean(false);
    AtomicReference<@Nullable Throwable> failureRef = new AtomicReference<>();
    LoadCampaignBox.loadSavegames(
        tempDir,
        new DeterministicSerializerLoopbackInterface<CampaignState[]>() {
          @Override
          public void loadSucceeded(CampaignState[] object) {
            succeeded.set(true);
          }

          @Override
          public void failed(Throwable e) {
            failureRef.set(e);
          }
        });

    assertFalse(succeeded.get());
    assertNotNull(failureRef.get());
  }
}
