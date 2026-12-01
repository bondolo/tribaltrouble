package com.oddlabs.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/// Unit tests for [PasswordHasher] and [CryptUtils].
final class PasswordHasherTest {

  @Test
  void hashUsesPhcFormatWithUniqueSaltsAndVerifiesCorrectPassword() {
    String hash1 = PasswordHasher.hash("correct horse battery staple");
    String hash2 = PasswordHasher.hash("correct horse battery staple");

    assertTrue(hash1.startsWith("$pbkdf2-sha256$i=600000$"));
    assertTrue(hash2.startsWith("$pbkdf2-sha256$i=600000$"));
    assertNotEquals(hash1, hash2);

    assertTrue(PasswordHasher.verify("correct horse battery staple", hash1));
    assertTrue(PasswordHasher.verify("correct horse battery staple", hash2));
    assertFalse(PasswordHasher.verify("wrong password", hash1));
    assertFalse(PasswordHasher.verify("", hash1));
  }

  @Test
  void hashRejectsOutOfRangeIterations() {
    assertThrows(IllegalArgumentException.class, () -> PasswordHasher.hash("pw", 0));
    assertThrows(IllegalArgumentException.class, () -> PasswordHasher.hash("pw", -5));
    assertThrows(IllegalArgumentException.class, () -> PasswordHasher.hash("pw", 5_000_001));
  }

  @Test
  void verifyRejectsMalformedAndLegacyHashes() {
    String valid = PasswordHasher.hash("secret", 1_000);
    assertTrue(PasswordHasher.verify("secret", valid));

    assertFalse(PasswordHasher.verify("secret", null));
    assertFalse(PasswordHasher.verify("secret", ""));
    assertFalse(PasswordHasher.verify("secret", "a94a8fe5ccb19ba61c4c0873d391e987982fbbd3"));
    assertFalse(PasswordHasher.verify("secret", "$argon2id$i=600000$AAAA$BBBB"));
    assertFalse(PasswordHasher.verify("secret", "pbkdf2-sha256$i=1000$AAAA$BBBB"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$i=1000$AAAA"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$i=1000$AAAA$BBBB$extra"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$x=1000$AAAA$BBBB"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$i=abc$AAAA$BBBB"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$i=0$AAAA$BBBB"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$i=-1$AAAA$BBBB"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$i=5000001$AAAA$BBBB"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$i=1000$!!!$BBBB"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$i=1000$$BBBB"));
    assertFalse(PasswordHasher.verify("secret", "$pbkdf2-sha256$i=1000$AAAA$"));
  }

  @Test
  void cryptUtilsDigestUsesStandardSha256HexWithLeadingZeros() {
    assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", CryptUtils.digest(""));
    assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", CryptUtils.digest("abc"));

    // "39" hashes to SHA-256 starting with "0b91..." — verifies leading zeros are preserved
    String hash39 = CryptUtils.digest("39");
    assertEquals(64, hash39.length());
    assertEquals("0b918943df0962bc7a1824c0555a389347b4febdc7cf9d1254406d80ce44e3f9", hash39);
  }

  @Test
  void dummyVerifyCompletesWithoutThrowing() {
    PasswordHasher.dummyVerify("nonexistent-user-password");
  }
}
