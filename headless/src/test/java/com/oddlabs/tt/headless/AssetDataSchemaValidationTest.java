package com.oddlabs.tt.headless;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/// Validates packaged asset data JSON manifests against their Draft 2020-12 JSON Schemas.
@NullMarked
@Tag("integration")
@Tag("release")
final class AssetDataSchemaValidationTest {
  private static final SchemaRegistry SCHEMA_REGISTRY =
      SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

  private record SchemaTarget(String dataResource, String schemaResource) {}

  private static Stream<SchemaTarget> schemaTargets() {
    return Stream.of(
        new SchemaTarget("/data/geometry-bounds.json", "/schemas/geometry-bounds.schema.json"),
        new SchemaTarget("/data/tribes.json", "/schemas/tribes.schema.json"),
        new SchemaTarget("/data/rules.json", "/schemas/rules.schema.json"));
  }

  @ParameterizedTest
  @MethodSource("schemaTargets")
  void packagedManifestMatchesSchema(SchemaTarget target) throws IOException {
    Schema schema = loadSchema(target.schemaResource());
    String json = readResource(target.dataResource());
    List<Error> errors = schema.validate(json, InputFormat.JSON);
    assertTrue(
        errors.isEmpty(),
        () ->
            target.dataResource()
                + " failed validation against "
                + target.schemaResource()
                + ":\n"
                + formatErrors(errors));
  }

  private static Schema loadSchema(String schemaResource) throws IOException {
    String schemaJson = readResource(schemaResource);
    return SCHEMA_REGISTRY.getSchema(schemaJson, InputFormat.JSON);
  }

  private static String readResource(String resourcePath) throws IOException {
    try (InputStream in = AssetDataSchemaValidationTest.class.getResourceAsStream(resourcePath)) {
      assertNotNull(in, () -> "Missing classpath resource: " + resourcePath);
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static String formatErrors(List<Error> errors) {
    return errors.stream().map(Error::toString).collect(Collectors.joining("\n"));
  }
}
