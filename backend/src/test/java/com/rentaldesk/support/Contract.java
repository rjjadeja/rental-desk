package com.rentaldesk.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Checks real responses against the frozen OpenAPI document. */
public final class Contract {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final JsonNode DOCUMENT = load();
  private static final Map<String, Schema> SCHEMAS = new ConcurrentHashMap<>();
  private static final Set<String> COMMON_CODES =
      Set.of("UNAUTHENTICATED", "TOKEN_EXPIRED", "LOCK_TIMEOUT");

  private Contract() {}

  public static JsonNode document() {
    return DOCUMENT;
  }

  static void check(String method, String path, int status, JsonNode body) {
    String route = route(path.replaceAll("\\?.*", ""));
    JsonNode operation = DOCUMENT.path("paths").path(route).path(method.toLowerCase());
    assertThat(operation.isMissingNode()).as("%s %s is in the contract", method, route).isFalse();
    JsonNode response = operation.path("responses").path(String.valueOf(status));
    assertThat(response.isMissingNode())
        .as("%s %s may answer %d with %s", method, route, status, body)
        .isFalse();
    if (status >= 400) {
      String code = body.path("code").asString();
      Set<String> allowed =
          response
              .path("x-error-codes")
              .valueStream()
              .map(JsonNode::asString)
              .collect(Collectors.toSet());
      assertThat(allowed.contains(code) || COMMON_CODES.contains(code))
          .as("%s %s may answer %d %s, listed are %s", method, route, status, code, allowed)
          .isTrue();
    }
    JsonNode content = response.path("content");
    if (content.isMissingNode()) {
      assertThat(body.isMissingNode()).as("%s %s has no body", method, route).isTrue();
      return;
    }
    JsonNode schema = content.valueStream().findFirst().orElseThrow().path("schema");
    Schema compiled =
        SCHEMAS.computeIfAbsent(method + " " + route + " " + status, key -> compile(schema));
    assertThat(compiled.validate(body)).as("%s %s %d: %s", method, route, status, body).isEmpty();
  }

  private static String route(String path) {
    String[] parts = path.split("/");
    return DOCUMENT.path("paths").propertyNames().stream()
        .filter(template -> matches(template.split("/"), parts))
        .min((a, b) -> Long.compare(variables(a), variables(b)))
        .orElseThrow(() -> new AssertionError(path + " is not in the contract"));
  }

  private static long variables(String template) {
    return Arrays.stream(template.split("/")).filter(part -> part.startsWith("{")).count();
  }

  private static boolean matches(String[] template, String[] parts) {
    if (template.length != parts.length) {
      return false;
    }
    for (int i = 0; i < parts.length; i++) {
      if (!template[i].startsWith("{") && !template[i].equals(parts[i])) {
        return false;
      }
    }
    return true;
  }

  private static Schema compile(JsonNode schema) {
    ObjectNode root = JSON.createObjectNode();
    root.put("$schema", "https://json-schema.org/draft/2020-12/schema");
    root.set("components", DOCUMENT.path("components"));
    root.putArray("allOf").add(schema);
    return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(root);
  }

  private static JsonNode load() {
    try (InputStream input = Files.newInputStream(Path.of("../docs/api/openapi.yaml"))) {
      return JSON.valueToTree(new Yaml().load(input));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
