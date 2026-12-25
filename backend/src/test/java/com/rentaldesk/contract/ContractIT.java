package com.rentaldesk.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.support.Api;
import com.rentaldesk.support.Contract;
import com.rentaldesk.support.IntegrationTest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The generated documentation and the design describe the same operations. */
class ContractIT extends IntegrationTest {

  @Test
  void everyOperationOfTheContractExistsAndNoOther() throws Exception {
    JsonNode generated = Api.JSON.readTree(get("/v3/api-docs").body());

    assertThat(operations(generated)).isEqualTo(operations(Contract.document()));
  }

  private static Map<String, String> operations(JsonNode document) {
    Map<String, String> operations = new TreeMap<>();
    document
        .path("paths")
        .forEachEntry((path, methods) ->
            methods.forEachEntry((method, operation) -> {
              if (operation.has("operationId")) {
                operations.put(operation.path("operationId").asString(), method + " " + path);
              }
            }));
    return operations;
  }

  @Test
  void healthNeedsNoSignIn() {
    assertThat(visitor().get("/health").expect(200).text("database")).isEqualTo("UP");
  }

  @Test
  void theDocumentationPageIsServed() throws Exception {
    assertThat(get("/swagger-ui.html").statusCode()).isIn(200, 302);
    assertThat(get("/swagger-ui/index.html").statusCode()).isEqualTo(200);
  }

  @Test
  void unknownPathsMethodsAndTypesGetProblemDocuments() throws Exception {
    assertThat(get("/api/v1/nothing").statusCode()).isIn(401, 404);
    assertThat(get("/").statusCode()).isIn(401, 404);
    HttpResponse<String> text =
        send(
            HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/auth/login"))
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("hello")));
    assertThat(text.statusCode()).isEqualTo(415);
    assertThat(text.body()).contains("UNSUPPORTED_MEDIA_TYPE");
    HttpResponse<String> large =
        send(
            HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("\"" + "x".repeat(300_000) + "\"")));
    assertThat(large.statusCode()).isEqualTo(413);
  }

  @Test
  void onlyTheFrontendMayCallFromABrowser() throws Exception {
    assertThat(preflight("http://localhost:5181").headers().firstValue(allowOrigin()))
        .hasValue("http://localhost:5181");
    assertThat(preflight("https://evil.example").headers().firstValue(allowOrigin())).isEmpty();
  }

  private static String allowOrigin() {
    return "Access-Control-Allow-Origin";
  }

  private HttpResponse<String> preflight(String origin) throws Exception {
    return send(
        HttpRequest.newBuilder(URI.create(baseUrl() + "/api/v1/bookings"))
            .header("Origin", origin)
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "authorization,idempotency-key")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody()));
  }

  private HttpResponse<String> get(String path) throws Exception {
    return send(HttpRequest.newBuilder(URI.create(baseUrl() + path)));
  }

  private static HttpResponse<String> send(HttpRequest.Builder request)
      throws IOException, InterruptedException {
    return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
