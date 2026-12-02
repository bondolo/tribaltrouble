package com.oddlabs.matchserver;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/// Tests database mode selection and startup failure behavior.
@NullMarked
final class DBUtilsTest {
  @Test
  void invalidPersistentDatabaseFailsInsteadOfFallingBack() {
    String invalidUrl = "jdbc:unsupported:database";

    IllegalStateException exception =
        assertThrows(IllegalStateException.class, () -> DBUtils.connect(invalidUrl, null, null));

    assertTrue(exception.getMessage().contains(invalidUrl));
    assertNotNull(exception.getCause());
  }

  @Test
  void emptyDatabaseUrlIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> DBUtils.connect("", null, null));
  }

  @Test
  void explicitInMemoryDatabaseInitializes() throws SQLException {
    try (DBUtils database = DBUtils.connect("jdbc:sqlite::memory:", null, null);
        Connection connection = database.createDatabaseConnection();
        PreparedStatement statement = connection.prepareStatement("SELECT count(*) FROM settings");
        ResultSet result = statement.executeQuery()) {
      assertTrue(result.next());
    }
  }
}
