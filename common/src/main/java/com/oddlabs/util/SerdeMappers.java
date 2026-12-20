package com.oddlabs.util;

import io.micronaut.serde.ObjectMapper;
import io.micronaut.serde.config.DeserializationConfiguration;
import io.micronaut.serde.config.SerializationConfiguration;
import io.micronaut.serde.config.annotation.SerdeConfig;

/// Shared, thread-safe Micronaut Serde {@link ObjectMapper} configurations used across codecs.
public final class SerdeMappers {
  private static final int DEFAULT_ARRAY_SIZE_THRESHOLD = 100;

  private static final SerializationConfiguration NON_NULL_SERIALIZATION =
      new SerializationConfiguration() {
        @Override
        public SerdeConfig.SerInclude getInclusion() {
          return SerdeConfig.SerInclude.NON_NULL;
        }

        @Override
        public boolean isAlwaysSerializeErrorsAsList() {
          return true;
        }
      };

  private static final DeserializationConfiguration STRICT_DESERIALIZATION =
      new DeserializationConfiguration() {
        @Override
        public boolean isIgnoreUnknown() {
          return true;
        }

        @Override
        public int getArraySizeThreshold() {
          return DEFAULT_ARRAY_SIZE_THRESHOLD;
        }

        @Override
        public boolean isStrictNullable() {
          return true;
        }
      };

  private static final ObjectMapper STRICT_JSON_MAPPER =
      ObjectMapper.getDefault().cloneWithConfiguration(null, NON_NULL_SERIALIZATION, STRICT_DESERIALIZATION);

  private SerdeMappers() {}

  /// Returns a shared JSON mapper that omits null fields on write, enforces strict nullability on read, and ignores
  /// unknown properties for forward compatibility.
  public static ObjectMapper strictJsonMapper() {
    return STRICT_JSON_MAPPER;
  }
}
