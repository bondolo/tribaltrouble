package com.oddlabs.util;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.jspecify.annotations.Nullable;

/// Salted PBKDF2-HMAC-SHA256 password hashing and constant-time verification using a PHC string encoding.
public final class PasswordHasher {
  private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
  private static final String FORMAT_ID = "pbkdf2-sha256";
  private static final int DEFAULT_ITERATIONS = 600_000;
  private static final int MAX_ITERATIONS = 5_000_000;
  private static final int SALT_BYTES = 16;
  private static final int KEY_BYTES = 32;
  private static final String DUMMY_HASH =
      "$"
          + FORMAT_ID
          + "$i="
          + DEFAULT_ITERATIONS
          + "$AAAAAAAAAAAAAAAAAAAAAA$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
  private static final SecureRandom RANDOM = new SecureRandom();

  public static String hash(String password) {
    return hash(password, DEFAULT_ITERATIONS);
  }

  static String hash(String password, int iterations) {
    if (iterations < 1 || iterations > MAX_ITERATIONS) {
      throw new IllegalArgumentException("Iterations out of range: " + iterations);
    }
    byte[] salt = new byte[SALT_BYTES];
    RANDOM.nextBytes(salt);
    byte[] derived = pbkdf2(password, salt, iterations, KEY_BYTES * Byte.SIZE);
    Base64.Encoder encoder = Base64.getEncoder().withoutPadding();
    return "$"
        + FORMAT_ID
        + "$i="
        + iterations
        + "$"
        + encoder.encodeToString(salt)
        + "$"
        + encoder.encodeToString(derived);
  }

  public static boolean verify(String password, String storedHash) {
    ParsedHash parsedHash = parseHash(storedHash);
    if (parsedHash == null) {
      return false;
    }
    byte[] actualHash =
        pbkdf2(password, parsedHash.salt(), parsedHash.iterations(), parsedHash.hash().length * Byte.SIZE);
    return MessageDigest.isEqual(parsedHash.hash(), actualHash);
  }

  public static boolean isSupportedHash(String storedHash) {
    return parseHash(storedHash) != null;
  }

  private static @Nullable ParsedHash parseHash(String storedHash) {
    String[] parts = storedHash.split("\\$", -1);
    if (parts.length != 5 || !parts[0].isEmpty() || !parts[1].equals(FORMAT_ID) || !parts[2].startsWith("i=")) {
      return null;
    }
    try {
      int iterations = Integer.parseInt(parts[2].substring(2));
      if (iterations < 1 || iterations > MAX_ITERATIONS) {
        return null;
      }
      Base64.Decoder decoder = Base64.getDecoder();
      byte[] salt = decoder.decode(parts[3]);
      byte[] hash = decoder.decode(parts[4]);
      if (salt.length == 0 || hash.length == 0) {
        return null;
      }
      return new ParsedHash(iterations, salt, hash);
    } catch (IllegalArgumentException _) {
      return null;
    }
  }

  /// Runs a dummy verification against a precomputed hash to equalize response timing when an account does not exist.
  public static void dummyVerify(String password) {
    verify(password, DUMMY_HASH);
  }

  private static byte[] pbkdf2(String password, byte[] salt, int iterations, int keyLengthBits) {
    char[] passwordChars = password.toCharArray();
    PBEKeySpec spec = new PBEKeySpec(passwordChars, salt, iterations, keyLengthBits);
    try {
      SecretKeyFactory factory = SecretKeyFactory.getInstance(ALGORITHM);
      return factory.generateSecret(spec).getEncoded();
    } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
      throw new IllegalStateException("PBKDF2 derivation failed", e);
    } finally {
      spec.clearPassword();
      Arrays.fill(passwordChars, '\0');
    }
  }

  /// Parsed components of a supported PBKDF2 hash.
  private record ParsedHash(int iterations, byte[] salt, byte[] hash) {}

  private PasswordHasher() {}
}
