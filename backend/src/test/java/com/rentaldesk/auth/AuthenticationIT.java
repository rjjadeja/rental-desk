package com.rentaldesk.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.support.Api;
import com.rentaldesk.support.Api.Response;
import com.rentaldesk.support.IntegrationTest;
import com.rentaldesk.support.TestShop;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AuthenticationIT extends IntegrationTest {

  private static final String LOGIN = "/api/v1/auth/login";
  private static final String REFRESH = "/api/v1/auth/refresh";
  private static final String ME = "/api/v1/me";

  private static Map<String, Object> signup(String email) {
    return new HashMap<>(
        Map.of(
            "shopName", "Café Müller Rentals",
            "ownerName", "Owner",
            "email", email,
            "password", TestShop.PASSWORD,
            "timezone", "Asia/Kolkata",
            "currency", "INR"));
  }

  private Response login(String email, String password) {
    return visitor().post(LOGIN, Map.of("email", email, "password", password));
  }

  @Test
  void signupCreatesAShopWithDefaultsAndSignsIn() {
    Api api = visitor();
    Response first = api.post("/api/v1/auth/signup", signup("One@Example.com")).expect(201);
    assertThat(first.text("shop/slug")).isEqualTo("cafe-muller-rentals");
    assertThat(first.at("shop/settings/advancePercent").asInt()).isEqualTo(25);
    assertThat(first.text("shop/settings/pickupTime")).isEqualTo("10:00");
    assertThat(first.text("user/email")).isEqualTo("one@example.com");
    api.setToken(first.text("accessToken"));
    assertThat(api.get(ME).expect(200).text("user/role")).isEqualTo("OWNER");

    Response second = visitor().post("/api/v1/auth/signup", signup("two@example.com")).expect(201);
    assertThat(second.text("shop/slug")).isEqualTo("cafe-muller-rentals-2");
    Map<String, Object> taken = signup("three@example.com");
    taken.put("slug", "cafe-muller-rentals");
    visitor().post("/api/v1/auth/signup", taken).expect(409, "SLUG_TAKEN");
  }

  @ParameterizedTest
  @CsvSource({
    "email, not-an-email",
    "password, short",
    "timezone, Mars/Base",
    "currency, XYZ",
    "slug, Not Valid",
    "slug, admin",
    "shopName, x"
  })
  void signupRefusesInvalidFields(String field, String value) {
    Map<String, Object> body = signup("someone@example.com");
    body.put(field, value);
    Response response = visitor().post("/api/v1/auth/signup", body);
    assertThat(response.status()).isEqualTo(400);
  }

  @Test
  void wrongEmailAndWrongPasswordLookTheSame() {
    TestShop shop = newShop();
    Response wrongPassword = login(shop.email, "wrong-password").expect(401, "INVALID_CREDENTIALS");
    Response wrongEmail =
        login("nobody@example.com", TestShop.PASSWORD).expect(401, "INVALID_CREDENTIALS");
    assertThat(wrongPassword.text("detail")).isEqualTo(wrongEmail.text("detail"));
  }

  @Test
  void theSameAccountInTwoShopsNeedsAChoice() {
    String email = UUID.randomUUID() + "@example.com";
    String first =
        visitor().post("/api/v1/auth/signup", signup(email)).expect(201).text("shop/slug");
    visitor().post("/api/v1/auth/signup", signup(email)).expect(201);

    Response choice = login(email, TestShop.PASSWORD).expect(409, "SHOP_REQUIRED");
    assertThat(choice.at("shops").size()).isEqualTo(2);
    Response chosen =
        visitor()
            .post(LOGIN, Map.of("email", email, "password", TestShop.PASSWORD, "shopSlug", first))
            .expect(200);
    assertThat(chosen.text("shop/slug")).isEqualTo(first);
  }

  @Test
  void refusesMissingTamperedAndExpiredTokens() {
    TestShop shop = newShop();
    String token = login(shop.email, TestShop.PASSWORD).expect(200).text("accessToken");
    visitor().get(ME).expect(401, "UNAUTHENTICATED");

    Api tampered = visitor();
    String[] parts = token.split("\\.");
    char changed = parts[2].charAt(5) == 'A' ? 'B' : 'A';
    for (String bad :
        List.of(
            "garbage",
            parts[0]
                + "."
                + parts[1]
                + "."
                + parts[2].substring(0, 5)
                + changed
                + parts[2].substring(6),
            // Header {"alg":"none"} and no signature.
            "eyJhbGciOiJub25lIn0." + parts[1] + ".")) {
      tampered.setToken(bad);
      tampered.get(ME).expect(401, "UNAUTHENTICATED");
    }

    Api expired = visitor();
    expired.setToken(token);
    expired.get(ME).expect(200);
    clock.advance(Duration.ofMinutes(16));
    expired.get(ME).expect(401, "TOKEN_EXPIRED");
  }

  @Test
  void aRefreshTokenWorksOnceAndReuseEndsTheSession() {
    TestShop shop = newShop();
    String first = login(shop.email, TestShop.PASSWORD).expect(200).text("refreshToken");
    String second = refresh(first).expect(200).text("refreshToken");
    assertThat(second).isNotEqualTo(first);

    clock.advance(Duration.ofSeconds(11));
    refresh(first).expect(401, "REFRESH_TOKEN_INVALID");
    refresh(second).expect(401, "REFRESH_TOKEN_INVALID");
    refresh("x".repeat(43)).expect(401, "REFRESH_TOKEN_INVALID");
  }

  @Test
  void signingOutEndsTheSession() {
    TestShop shop = newShop();
    String token = login(shop.email, TestShop.PASSWORD).expect(200).text("refreshToken");
    visitor().post("/api/v1/auth/logout", Map.of("refreshToken", token)).expect(204);
    refresh(token).expect(401, "REFRESH_TOKEN_INVALID");
  }

  @Test
  void ownersManageUsers() {
    TestShop shop = newShop();
    Map<String, Object> body =
        Map.of(
            "name",
            "Asha",
            "email",
            "asha-" + shop.slug + "@example.com",
            "password",
            TestShop.PASSWORD,
            "role",
            "STAFF");
    String id = shop.owner.post("/api/v1/users", body).expect(201).id();
    shop.owner.post("/api/v1/users", body).expect(409, "EMAIL_TAKEN");
    Response session = login("asha-" + shop.slug + "@example.com", TestShop.PASSWORD).expect(200);
    assertThat(shop.owner.get("/api/v1/users").at("totalItems").asInt()).isEqualTo(2);

    String path = "/api/v1/users/" + id;
    shop.owner.patch(path, Map.of()).expect(400, "VALIDATION_FAILED");
    shop.owner.patch(path, Map.of("active", false)).expect(200);
    refresh(session.text("refreshToken")).expect(401, "REFRESH_TOKEN_INVALID");
    login("asha-" + shop.slug + "@example.com", TestShop.PASSWORD)
        .expect(401, "INVALID_CREDENTIALS");
  }

  @Test
  void theLastOwnerStays() {
    TestShop shop = newShop();
    String path = "/api/v1/users/" + shop.owner.get(ME).text("user/id");
    shop.owner.patch(path, Map.of("active", false)).expect(409, "LAST_OWNER");
    shop.owner.patch(path, Map.of("role", "STAFF")).expect(409, "LAST_OWNER");
    shop.owner.patch(path, Map.of("name", "New name")).expect(200);
  }

  @Test
  void staffCannotUseOwnerOperations() {
    TestShop shop = newShop();
    String item = shop.unique("Camera", 1, 0);
    Api staff = shop.staff();
    Map<String, Object> empty = Map.of();
    for (String[] call :
        new String[][] {
          {"POST", "/api/v1/items"},
          {"PUT", "/api/v1/items/" + item},
          {"DELETE", "/api/v1/items/" + item},
          {"POST", "/api/v1/items/" + item + "/units"},
          {"PUT", "/api/v1/shop"},
          {"GET", "/api/v1/users"},
          {"POST", "/api/v1/users"},
          {"PATCH", "/api/v1/users/" + item},
          {"GET", "/api/v1/reports/revenue"},
          {"GET", "/api/v1/reports/utilisation"}
        }) {
      staff
          .send(call[0], call[1], "GET".equals(call[0]) ? null : empty, Map.of())
          .expect(403, "FORBIDDEN");
    }
    staff.get("/api/v1/items").expect(200);
    staff.get("/api/v1/reports/overdue").expect(200);
  }

  @Test
  void signInAttemptsAreLimited() {
    TestShop shop = newShop();
    Api client = visitor();
    Map<String, Object> wrong = Map.of("email", shop.email, "password", "wrong-password");
    for (int i = 0; i < 10; i++) {
      client.post(LOGIN, wrong).expect(401);
    }
    Response limited = client.post(LOGIN, wrong).expect(429, "RATE_LIMITED");
    assertThat(Integer.parseInt(limited.header("Retry-After"))).isBetween(1, 60);
  }

  private Response refresh(String token) {
    return visitor().post(REFRESH, Map.of("refreshToken", token));
  }
}
