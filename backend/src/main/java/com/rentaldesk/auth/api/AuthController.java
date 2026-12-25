package com.rentaldesk.auth.api;

import com.rentaldesk.auth.domain.AuthService;
import com.rentaldesk.auth.domain.TokenService;
import com.rentaldesk.auth.domain.UserService;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.tenant.api.ShopResponse;
import com.rentaldesk.tenant.domain.Currency;
import com.rentaldesk.tenant.domain.ShopService;
import com.rentaldesk.tenant.domain.TenantContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Auth")
class AuthController {

  private final AuthService auth;
  private final UserService users;
  private final ShopService shops;

  record SignupRequest(
      @NotNull @Size(min = 2, max = 120) String shopName,
      @Pattern(regexp = Texts.SLUG) String slug,
      @NotNull @Size(min = 1, max = 120) String ownerName,
      @NotNull @Pattern(regexp = Texts.EMAIL) @Size(max = 254) String email,
      @NotNull @PasswordFormat String password,
      @NotNull @Size(max = 64) String timezone,
      @NotNull Currency currency) {

    SignupRequest {
      shopName = Texts.strip(shopName);
      ownerName = Texts.strip(ownerName);
      email = Texts.email(email);
    }

    AuthService.Signup toSignup() {
      if (!ZoneId.getAvailableZoneIds().contains(timezone)) {
        throw ProblemException.invalid("timezone", "is not a known time zone");
      }
      return new AuthService.Signup(
          shopName, slug, ownerName, email, password, ZoneId.of(timezone), currency);
    }
  }

  record LoginRequest(
      @NotNull @Pattern(regexp = Texts.EMAIL) @Size(max = 254) String email,
      @NotNull @Size(min = 1, max = 72) String password,
      @Pattern(regexp = Texts.SLUG) String shopSlug) {

    LoginRequest {
      email = Texts.email(email);
    }
  }

  record RefreshRequest(@NotNull @Size(min = 43, max = 43) String refreshToken) {}

  record TokenResponse(
      String accessToken,
      String tokenType,
      long expiresIn,
      String refreshToken,
      long refreshExpiresIn,
      UserResponse user,
      ShopResponse shop) {

    static TokenResponse of(AuthService.Session session) {
      return new TokenResponse(
          session.accessToken(),
          "Bearer",
          TokenService.ACCESS_LIFETIME.toSeconds(),
          session.refreshToken().value(),
          session.refreshToken().expiresInSeconds(),
          UserResponse.of(session.user()),
          ShopResponse.of(session.shop()));
    }
  }

  record Me(UserResponse user, ShopResponse shop) {}

  @PostMapping("/auth/signup")
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(operationId = "signup", summary = "Create a shop and its owner")
  @SecurityRequirements
  TokenResponse signup(@Valid @RequestBody SignupRequest request) {
    return TokenResponse.of(auth.signup(request.toSignup()));
  }

  @PostMapping("/auth/login")
  @Operation(operationId = "login", summary = "Sign in")
  @SecurityRequirements
  TokenResponse login(@Valid @RequestBody LoginRequest request) {
    return TokenResponse.of(auth.login(request.email(), request.password(), request.shopSlug()));
  }

  @PostMapping("/auth/refresh")
  @Operation(operationId = "refreshToken", summary = "Exchange a refresh token for a new pair")
  @SecurityRequirements
  TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
    return TokenResponse.of(auth.refresh(request.refreshToken()));
  }

  @PostMapping("/auth/logout")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @Operation(operationId = "logout", summary = "End the session")
  @SecurityRequirements
  void logout(@Valid @RequestBody RefreshRequest request) {
    auth.logout(request.refreshToken());
  }

  @GetMapping("/me")
  @Operation(operationId = "getMe", summary = "Current user and shop")
  Me me() {
    return new Me(
        UserResponse.of(users.get(TenantContext.actor().userId())),
        ShopResponse.of(shops.current()));
  }
}
