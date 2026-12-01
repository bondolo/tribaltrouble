package com.oddlabs.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/// Client-side cryptographic hashing helpers.
public final class CryptUtils {
  private static final String DIGEST_ALGORITHM = "SHA-256";
  private static final HexFormat HEX = HexFormat.of();

  public static String digest(String str) {
    try {
      MessageDigest md = MessageDigest.getInstance(DIGEST_ALGORITHM);
      return HEX.formatHex(md.digest(str.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new UnsupportedOperationException(e);
    }
  }

  private CryptUtils() {}
}
