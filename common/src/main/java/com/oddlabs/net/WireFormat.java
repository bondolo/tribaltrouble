package com.oddlabs.net;

/// Wire encoding identifier and format version advertised by a [MessageCodec].
public record WireFormat(int codecId, int version) {
  static final int CODEC_RAW = 0; // packed, big endian
  public static final int CODEC_JSON = 1;
  public static final int CODEC_CBOR = 2;

  static final WireFormat RAW_V1 = new WireFormat(CODEC_RAW, 1);
  public static final WireFormat JSON_V1 = new WireFormat(CODEC_JSON, 1);

  private static final int MAX_CODEC_ID = 0xFF;
  private static final int MAX_VERSION = 0xFFFF;

  public WireFormat {
    if (codecId < 0 || codecId > MAX_CODEC_ID) {
      throw new IllegalArgumentException("codecId out of range [0, 255]: " + codecId);
    }
    if (version < 0 || version > MAX_VERSION) {
      throw new IllegalArgumentException("version out of range [0, 65535]: " + version);
    }
  }
}
