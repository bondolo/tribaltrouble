package com.oddlabs.tt.base.global;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Properties;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Verifies generated build metadata loading and parsing fallbacks in {@link BuildInfo}.
@NullMarked
final class BuildInfoTest {

  @Test
  void loadsGeneratedBuildMetadataFromClasspath() {
    assertEquals("2.0", BuildInfo.version());
    String commit = BuildInfo.commit();
    assertNotNull(commit);
    if (!commit.isEmpty()) {
      assertTrue(commit.matches("[0-9a-f]+"), "Expected hex git commit, got: " + commit);
      assertEquals("2.0 (" + commit + ")", BuildInfo.displayVersion());
    } else {
      assertEquals("2.0", BuildInfo.displayVersion());
    }
  }

  @Test
  void fallsBackToDefaultWhenResourceStreamIsNull() {
    BuildInfo.Metadata metadata = BuildInfo.load(null);
    assertEquals("dev", metadata.version());
    assertEquals("", metadata.commit());
    assertEquals("dev", metadata.displayVersion());
  }

  @Test
  void parsesVersionAndCommitCombinations() {
    Properties full = new Properties();
    full.setProperty(BuildInfo.KEY_VERSION, " 2.0 ");
    full.setProperty(BuildInfo.KEY_COMMIT, " abc1234 ");
    BuildInfo.Metadata fullMeta = BuildInfo.parse(full);
    assertEquals("2.0", fullMeta.version());
    assertEquals("abc1234", fullMeta.commit());
    assertEquals("2.0 (abc1234)", fullMeta.displayVersion());

    Properties versionOnly = new Properties();
    versionOnly.setProperty(BuildInfo.KEY_VERSION, "2.0");
    versionOnly.setProperty(BuildInfo.KEY_COMMIT, "   ");
    BuildInfo.Metadata versionOnlyMeta = BuildInfo.parse(versionOnly);
    assertEquals("2.0", versionOnlyMeta.version());
    assertEquals("", versionOnlyMeta.commit());
    assertEquals("2.0", versionOnlyMeta.displayVersion());

    Properties blankVersionWithCommit = new Properties();
    blankVersionWithCommit.setProperty(BuildInfo.KEY_VERSION, "  ");
    blankVersionWithCommit.setProperty(BuildInfo.KEY_COMMIT, "deadbee");
    BuildInfo.Metadata blankVersionMeta = BuildInfo.parse(blankVersionWithCommit);
    assertEquals("dev", blankVersionMeta.version());
    assertEquals("deadbee", blankVersionMeta.commit());
    assertEquals("dev (deadbee)", blankVersionMeta.displayVersion());

    Properties empty = new Properties();
    BuildInfo.Metadata emptyMeta = BuildInfo.parse(empty);
    assertEquals("dev", emptyMeta.version());
    assertEquals("", emptyMeta.commit());
    assertEquals("dev", emptyMeta.displayVersion());
  }
}
