package com.rentaldesk.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Sends requests like a browser would, and checks every response against the contract. */
public final class Api {

  public static final JsonMapper JSON = JsonMapper.builder().build();

  private static final HttpClient HTTP =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
  private static final AtomicInteger ADDRESSES = new AtomicInteger();

  private final String baseUrl;
  private final String address;
  private String token;

  public Api(String baseUrl) {
    this.baseUrl = baseUrl;
    this.address = "client-" + ADDRESSES.incrementAndGet();
  }

  /** A response with its parsed body. */
  public record Response(int status, JsonNode body, HttpResponse<byte[]> raw) {

    /** Fails with the body in the message when the status differs. */
    public Response expect(int expected) {
      assertThat(status).as("%s", body).isEqualTo(expected);
      return this;
    }

    public Response expect(int expected, String code) {
      expect(expected);
      assertThat(body.path("code").asString()).as("%s", body).isEqualTo(code);
      return this;
    }

    /** The text at a path such as {@code settlement/outstanding}. */
    public String text(String path) {
      return at(path).asString();
    }

    public JsonNode at(String path) {
      return body.at("/" + path);
    }

    public String id() {
      return text("id");
    }

    public String header(String name) {
      return raw.headers().firstValue(name).orElse(null);
    }
  }

  public void setToken(String token) {
    this.token = token;
  }

  public Response get(String path) {
    return send("GET", path, null, Map.of());
  }

  public Response post(String path, Object body) {
    return send("POST", path, body, Map.of("Idempotency-Key", UUID.randomUUID().toString()));
  }

  public Response post(String path, Object body, String key) {
    return send("POST", path, body, Map.of("Idempotency-Key", key));
  }

  public Response put(String path, Object body) {
    return send("PUT", path, body, Map.of());
  }

  public Response patch(String path, Object body) {
    return send("PATCH", path, body, Map.of());
  }

  public Response delete(String path) {
    return send("DELETE", path, null, Map.of());
  }

  /** Sends an object as JSON, or a text exactly as it is. */
  public Response send(String method, String path, Object body, Map<String, String> headers) {
    HttpRequest.BodyPublisher publisher =
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(
                body instanceof String text ? text : JSON.writeValueAsString(body));
    return exchange(method, path, publisher, body == null ? null : "application/json", headers);
  }

  public Response upload(byte[] file) {
    String boundary = "----test-boundary";
    byte[] head =
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"photo.jpg\"\r\n"
                + "Content-Type: image/jpeg\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8);
    byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
    return exchange(
        "POST",
        "/api/v1/photos",
        HttpRequest.BodyPublishers.ofByteArrays(List.of(head, file, tail)),
        "multipart/form-data; boundary=" + boundary,
        Map.of());
  }

  private Response exchange(
      String method,
      String path,
      HttpRequest.BodyPublisher body,
      String contentType,
      Map<String, String> headers) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(baseUrl + path))
            .timeout(Duration.ofSeconds(60))
            .header("X-Test-Address", address)
            .method(method, body);
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    if (contentType != null) {
      request.header("Content-Type", contentType);
    }
    headers.forEach(request::header);
    try {
      HttpResponse<byte[]> response =
          HTTP.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
      String type = response.headers().firstValue("Content-Type").orElse("");
      JsonNode parsed =
          type.contains("json") && response.body().length > 0
              ? JSON.readTree(response.body())
              : JSON.missingNode();
      if (!type.startsWith("image/")) {
        Contract.check(method, path, response.statusCode(), parsed);
      }
      return new Response(response.statusCode(), parsed, response);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
