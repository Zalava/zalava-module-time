package org.zalava.modules.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zalava.api.InvocationContext;
import org.zalava.api.ZalavaOperationResult;
import org.zalava.api.ZalavaProvider;
import org.zalava.api.ZalavaToolDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceAccessPolicy;
import org.zalava.api.extensions.surfaces.SurfaceActionDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceActionRequest;
import org.zalava.api.extensions.surfaces.SurfaceActionResult;
import org.zalava.api.extensions.surfaces.SurfaceApiVersion;
import org.zalava.api.extensions.surfaces.SurfaceDescriptor;
import org.zalava.api.extensions.surfaces.SurfaceItem;
import org.zalava.api.extensions.surfaces.SurfaceSection;
import org.zalava.api.extensions.surfaces.SurfaceSectionKind;
import org.zalava.api.extensions.surfaces.SurfaceSnapshot;
import org.zalava.api.testing.ConfigFixture;
import org.zalava.api.testing.ModuleContractKit;
import org.zalava.api.testing.ProviderFixture;
import org.zalava.api.testing.SurfaceExtensionFixture;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Exercises the real built module JAR at the stable {@code module-api} boundary through the
 * released contract kit. Host-owned resolution, validation, permissions and persistence stay
 * covered by Zalava.
 */
class TimeZalavaModuleTest {

  private static final String MODULE_ID = "zalava-module-time";
  private static final String FACTORY_ID = "jdk-time";
  private static final String PROVIDER_ID = "jdk-time";
  private static final String CURRENT_TIME = "current_time";
  private static final String CONVERT_TIME = "convert_time";

  private ModuleContractKit kit;

  @BeforeEach
  void loadTheBuiltArtifact() {
    Path artifact = Path.of(System.getProperty("module.artifact"));
    String version = System.getProperty("module.version");
    kit = ModuleContractKit.load(artifact, List.of(), MODULE_ID, version);
  }

  @AfterEach
  void closeTheArtifact() throws Exception {
    if (kit != null) {
      kit.close();
    }
  }

  @Test
  void loadsTheModuleFromTheBuiltArtifact() {
    assertThat(kit.module().getClass().getClassLoader()).isNotSameAs(getClass().getClassLoader());
    assertThat(
            kit.module().getClass().getProtectionDomain().getCodeSource().getLocation().toString())
        .endsWith(".jar");
  }

  @Test
  void exposesTheModuleOwnedDescriptorAndEmptyConfigurationContract() {
    assertThat(kit.moduleId()).isEqualTo(MODULE_ID);
    assertThat(kit.version()).isEqualTo(System.getProperty("module.version"));

    Map<String, Object> schema = kit.module().configuration().jsonSchema();
    assertThat(schema).containsEntry("type", "object");
    assertThat(schema.get("properties")).isInstanceOf(Map.class);
    assertThat((Map<?, ?>) schema.get("properties")).isEmpty();
  }

  @Test
  void createsTheReadOnlyProviderAndDeclaresItsTools() {
    try (ProviderFixture providers = kit.providers(ConfigFixture.empty())) {
      ZalavaProvider provider = providers.requireProvider(PROVIDER_ID);

      assertThat(providers.providers()).hasSize(1);
      assertThat(provider.descriptor().moduleId()).isEqualTo(MODULE_ID);
      assertThat(provider.descriptor().providerType()).isEqualTo("time");
      assertThat(provider.listTools().stream().map(ZalavaToolDescriptor::name))
          .containsExactly(CURRENT_TIME, CONVERT_TIME);
      assertThat(provider.listTools())
          .allSatisfy(tool -> assertThat(tool.sideEffecting()).isFalse());

      ZalavaToolDescriptor convert = providers.requireTool(PROVIDER_ID, CONVERT_TIME);
      assertThat(convert.inputSchema()).containsEntry("required", List.of("targetZoneId"));
    }
  }

  @Test
  void createsItsProviderWhenTheHostSuppliesScopedConfigurationAndSecrets() {
    ConfigFixture configuration =
        ConfigFixture.empty()
            .factoryConfiguration(MODULE_ID, FACTORY_ID, Map.of("clock", "system"))
            .secrets(MODULE_ID, reference -> Optional.of(reference.toCharArray()));

    try (ProviderFixture providers = kit.providers(configuration)) {
      assertThat(providers.requireProvider(PROVIDER_ID).listTools()).hasSize(2);
    }
  }

  @Test
  void defaultsCurrentTimeToUtcWithConsistentInstantAndZone() {
    try (ProviderFixture providers = kit.providers()) {
      ZalavaOperationResult result =
          providers.invoke(
              PROVIDER_ID,
              CURRENT_TIME,
              new tools.jackson.databind.json.JsonMapper()
                  .convertValue(
                      arguments(),
                      new tools.jackson.core.type.TypeReference<
                          java.util.Map<String, Object>>() {}));
      assertThat(result.success()).isTrue();
      Map<String, Object> content = content(result);

      assertThat(content).containsEntry("zoneId", "UTC").containsEntry("offset", "Z");
      assertThat(ZonedDateTime.parse(text(content, "zonedDateTime")).toInstant())
          .isEqualTo(Instant.parse(text(content, "instant")));
    }
  }

  @Test
  void currentTimeUsesTheRequestedIanaZone() {
    try (ProviderFixture providers = kit.providers()) {
      ZalavaOperationResult result =
          providers.invoke(
              PROVIDER_ID,
              CURRENT_TIME,
              new tools.jackson.databind.json.JsonMapper()
                  .convertValue(
                      arguments().put("zoneId", "Europe/Madrid"),
                      new tools.jackson.core.type.TypeReference<
                          java.util.Map<String, Object>>() {}));
      assertThat(result.success()).isTrue();
      Map<String, Object> content = content(result);

      assertThat(content).containsEntry("zoneId", "Europe/Madrid");
      assertThat(ZonedDateTime.parse(text(content, "zonedDateTime")).toInstant())
          .isEqualTo(Instant.parse(text(content, "instant")));
    }
  }

  @Test
  void convertsFixedInstantToFixedTargetZone() {
    try (ProviderFixture providers = kit.providers()) {
      ZalavaOperationResult result =
          providers.invoke(
              PROVIDER_ID,
              CONVERT_TIME,
              new tools.jackson.databind.json.JsonMapper()
                  .convertValue(
                      arguments()
                          .put("instant", "2026-01-01T00:00:00Z")
                          .put("targetZoneId", "America/New_York"),
                      new tools.jackson.core.type.TypeReference<
                          java.util.Map<String, Object>>() {}));
      assertThat(result.success()).isTrue();
      Map<String, Object> content = content(result);

      assertThat(content)
          .containsEntry("instant", "2026-01-01T00:00:00Z")
          .containsEntry("zoneId", "America/New_York")
          .containsEntry("offset", "-05:00")
          .containsEntry("zonedDateTime", "2025-12-31T19:00-05:00[America/New_York]");
    }
  }

  @Test
  void convertsFixedZonedDateTimeToFixedTargetZone() {
    try (ProviderFixture providers = kit.providers()) {
      ZalavaOperationResult result =
          providers.invoke(
              PROVIDER_ID,
              CONVERT_TIME,
              new tools.jackson.databind.json.JsonMapper()
                  .convertValue(
                      arguments()
                          .put("zonedDateTime", "2026-06-17T14:34:56+02:00[Europe/Madrid]")
                          .put("targetZoneId", "UTC"),
                      new tools.jackson.core.type.TypeReference<
                          java.util.Map<String, Object>>() {}));
      assertThat(result.success()).isTrue();
      Map<String, Object> content = content(result);

      assertThat(content)
          .containsEntry("instant", "2026-06-17T12:34:56Z")
          .containsEntry("zoneId", "UTC")
          .containsEntry("offset", "Z")
          .containsEntry("zonedDateTime", "2026-06-17T12:34:56Z[UTC]");
    }
  }

  @Test
  void rejectsMissingAndAmbiguousConversionInputs() {
    try (ProviderFixture providers = kit.providers()) {
      assertThat(
              content(
                  providers.invoke(
                      PROVIDER_ID,
                      CONVERT_TIME,
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              arguments().put("targetZoneId", "UTC"),
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}))))
          .isEqualTo(Map.of("error", "Provide exactly one of instant or zonedDateTime"));

      assertThat(
              content(
                  providers.invoke(
                      PROVIDER_ID,
                      CONVERT_TIME,
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              arguments()
                                  .put("instant", "2026-01-01T00:00:00Z")
                                  .put("zonedDateTime", "2026-01-01T01:00:00+01:00[Europe/Madrid]")
                                  .put("targetZoneId", "UTC"),
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}))))
          .isEqualTo(Map.of("error", "Provide exactly one of instant or zonedDateTime"));
    }
  }

  @Test
  void rejectsMalformedDateTimeAndUnknownZones() {
    try (ProviderFixture providers = kit.providers()) {
      ZalavaOperationResult malformed =
          providers.invoke(
              PROVIDER_ID,
              CONVERT_TIME,
              new tools.jackson.databind.json.JsonMapper()
                  .convertValue(
                      arguments().put("instant", "not-a-date").put("targetZoneId", "UTC"),
                      new tools.jackson.core.type.TypeReference<
                          java.util.Map<String, Object>>() {}));
      assertThat(malformed.success()).isFalse();
      assertThat(content(malformed)).containsEntry("error", "Invalid date-time value");

      ZalavaOperationResult unknown =
          providers.invoke(
              PROVIDER_ID,
              CURRENT_TIME,
              new tools.jackson.databind.json.JsonMapper()
                  .convertValue(
                      arguments().put("zoneId", "Mars/Base"),
                      new tools.jackson.core.type.TypeReference<
                          java.util.Map<String, Object>>() {}));
      assertThat(unknown.success()).isFalse();
      assertThat(content(unknown)).isEqualTo(Map.of("error", "Unknown IANA time zone: Mars/Base"));
    }
  }

  private static ObjectNode arguments() {
    return JsonNodeFactory.instance.objectNode();
  }

  @Test
  void handlesAbsentBlankAndExplicitNullArgumentsWithoutLosingValidation() {
    try (ProviderFixture providers = kit.providers()) {
      ZalavaProvider provider = providers.requireProvider(PROVIDER_ID);
      assertThat(provider.capabilities().supportsTools()).isTrue();
      assertThat(
              provider
                  .callTool(
                      CURRENT_TIME,
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              null,
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}),
                      org.zalava.api.InvocationContext.system())
                  .success())
          .isTrue();
      assertThat(
              providers
                  .invoke(
                      PROVIDER_ID,
                      CURRENT_TIME,
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              arguments().putNull("zoneId"),
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}))
                  .success())
          .isTrue();
      assertThat(
              content(
                  providers.invoke(
                      PROVIDER_ID,
                      CURRENT_TIME,
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              arguments().put("zoneId", " "),
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}))))
          .containsEntry("zoneId", "UTC");
      assertThat(
              content(
                  provider.callTool(
                      CONVERT_TIME,
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              null,
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}),
                      org.zalava.api.InvocationContext.system())))
          .containsEntry("error", "Arguments are required");
      assertThat(
              content(
                  providers.invoke(
                      PROVIDER_ID,
                      CONVERT_TIME,
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              arguments(),
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}))))
          .containsEntry("error", "targetZoneId is required");
      assertThat(
              content(
                  providers.invoke(
                      PROVIDER_ID,
                      CONVERT_TIME,
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              arguments().put("targetZoneId", "Mars/Base"),
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}))))
          .containsEntry("error", "Unknown IANA time zone: Mars/Base");
      assertThat(
              provider
                  .callTool(
                      "unknown",
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              arguments(),
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}),
                      org.zalava.api.InvocationContext.system())
                  .success())
          .isFalse();
      assertThat(
              content(
                  providers.invoke(
                      PROVIDER_ID,
                      CONVERT_TIME,
                      new tools.jackson.databind.json.JsonMapper()
                          .convertValue(
                              arguments()
                                  .put("zonedDateTime", "2026-01-01T01:00:00+01:00")
                                  .put("targetZoneId", "UTC"),
                              new tools.jackson.core.type.TypeReference<
                                  java.util.Map<String, Object>>() {}))))
          .containsEntry("instant", "2026-01-01T00:00:00Z");
    }
  }

  @Test
  void declaresWorldClockSurfaceAndSupportsActorIsolatedZoneSelection() {
    SurfaceExtensionFixture surfaces = kit.surfaces();
    assertThat(surfaces.descriptors()).hasSize(1);
    SurfaceDescriptor descriptor = surfaces.descriptors().getFirst();
    assertThat(descriptor.surfaceId()).isEqualTo("world-clock");
    assertThat(descriptor.apiVersion()).isEqualTo(SurfaceApiVersion.V1);
    assertThat(descriptor.accessPolicy()).isEqualTo(SurfaceAccessPolicy.AUTHENTICATED_ACTOR);
    assertThat(descriptor.actions().stream().map(SurfaceActionDescriptor::actionId))
        .containsExactly("select-zone", "reset-zone");

    InvocationContext alice = new InvocationContext("alice", true, Map.of());
    InvocationContext bob = new InvocationContext("bob", true, Map.of());
    InvocationContext blankActor = new InvocationContext(" ", true, Map.of());

    SurfaceSnapshot initial = surfaces.render("world-clock", alice);
    assertThat(initial.summary()).isEqualTo("Current time in UTC");
    assertThat(initial.sections()).hasSize(2);
    assertThat(initial.sections().get(0).kind()).isEqualTo(SurfaceSectionKind.KEY_VALUE);
    assertThat(initial.sections().get(0).heading()).isEqualTo("Selected time zone");
    assertThat(initial.sections().get(1).kind()).isEqualTo(SurfaceSectionKind.ITEM_LIST);
    assertThat(initial.sections().get(1).heading()).isEqualTo("Quick time zones");

    SurfaceActionResult selected =
        surfaces.invokeAction(
            "world-clock", "select-zone", Map.of("zoneId", "Europe/Madrid"), alice);
    assertThat(selected.status()).isEqualTo(SurfaceActionResult.Status.ACCEPTED);
    assertThat(selected.updatedSnapshot().summary()).isEqualTo("Current time in Europe/Madrid");
    SurfaceSection quickZones = selected.updatedSnapshot().sections().get(1);
    SurfaceItem madridItem =
        quickZones.items().stream()
            .filter(item -> item.title().equals("Europe/Madrid"))
            .findFirst()
            .orElseThrow();
    assertThat(madridItem.actionId()).isEqualTo("reset-zone");
    assertThat(madridItem.badge()).startsWith("Selected · ");

    assertThat(surfaces.render("world-clock", bob).summary()).isEqualTo("Current time in UTC");
    assertThat(surfaces.render("world-clock", blankActor).summary())
        .isEqualTo("Current time in UTC");

    SurfaceActionResult reset = surfaces.invokeAction("world-clock", "reset-zone", Map.of(), alice);
    assertThat(reset.status()).isEqualTo(SurfaceActionResult.Status.ACCEPTED);
    assertThat(reset.updatedSnapshot().summary()).isEqualTo("Current time in UTC");

    SurfaceActionResult selectedUtc =
        surfaces.invokeAction("world-clock", "select-zone", Map.of("zoneId", "UTC"), alice);
    assertThat(selectedUtc.status()).isEqualTo(SurfaceActionResult.Status.ACCEPTED);
    assertThat(selectedUtc.updatedSnapshot().summary()).isEqualTo("Current time in UTC");
  }

  @Test
  void rejectsInvalidZoneValuesAndUndeclaredSurfaceActions() {
    SurfaceExtensionFixture surfaces = kit.surfaces();
    InvocationContext alice = new InvocationContext("alice", true, Map.of());

    SurfaceActionResult blank =
        surfaces.invokeAction("world-clock", "select-zone", Map.of("zoneId", " "), alice);
    assertThat(blank.status()).isEqualTo(SurfaceActionResult.Status.VALIDATION_FAILED);
    assertThat(blank.fieldErrors()).containsKey("zoneId");

    SurfaceActionResult missing =
        surfaces.invokeAction("world-clock", "select-zone", Map.of(), alice);
    assertThat(missing.status()).isEqualTo(SurfaceActionResult.Status.VALIDATION_FAILED);
    assertThat(missing.fieldErrors()).containsKey("zoneId");

    SurfaceActionResult unknownZone =
        surfaces.invokeAction("world-clock", "select-zone", Map.of("zoneId", "Mars/Base"), alice);
    assertThat(unknownZone.status()).isEqualTo(SurfaceActionResult.Status.VALIDATION_FAILED);
    assertThat(unknownZone.fieldErrors()).containsKey("zoneId");

    assertThatThrownBy(() -> surfaces.invokeAction("world-clock", "undeclared", Map.of(), alice))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("undeclared");

    SurfaceActionResult directRejected =
        kit.module()
            .surfaceExtensions()
            .getFirst()
            .handleAction(new SurfaceActionRequest("world-clock", "undeclared", Map.of(), alice));
    assertThat(directRejected.status()).isEqualTo(SurfaceActionResult.Status.REJECTED);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> content(ZalavaOperationResult result) {
    return (Map<String, Object>) result.content();
  }

  private static String text(Map<String, Object> content, String field) {
    return (String) content.get(field);
  }
}
