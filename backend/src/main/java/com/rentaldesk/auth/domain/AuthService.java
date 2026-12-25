package com.rentaldesk.auth.domain;

import com.rentaldesk.auth.infra.AppUserRepository;
import com.rentaldesk.auth.infra.CredentialRepository;
import com.rentaldesk.auth.infra.CredentialRepository.Candidate;
import com.rentaldesk.auth.infra.CredentialRepository.StoredToken;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.SqlErrors;
import com.rentaldesk.common.infra.TransactionRetry;
import com.rentaldesk.tenant.domain.Actor;
import com.rentaldesk.tenant.domain.Currency;
import com.rentaldesk.tenant.domain.Role;
import com.rentaldesk.tenant.domain.ShopService;
import com.rentaldesk.tenant.domain.Tenant;
import com.rentaldesk.tenant.domain.TenantContext;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

  private static final int MAX_SHOPS_PER_EMAIL = 5;
  private static final int SLUG_ATTEMPTS = 3;

  private final CredentialRepository credentials;
  private final AppUserRepository users;
  private final ShopService shops;
  private final TokenService tokens;
  private final PasswordEncoder passwords;
  private final TransactionRetry transactions;
  private final TimeSource time;
  private final String dummyHash;

  public AuthService(
      CredentialRepository credentials,
      AppUserRepository users,
      ShopService shops,
      TokenService tokens,
      PasswordEncoder passwords,
      TransactionRetry transactions,
      TimeSource time) {
    this.credentials = credentials;
    this.users = users;
    this.shops = shops;
    this.tokens = tokens;
    this.passwords = passwords;
    this.transactions = transactions;
    this.time = time;
    this.dummyHash = passwords.encode("no user has this password");
  }

  /** A signed in user with new tokens. */
  public record Session(
      String accessToken, TokenService.RefreshToken refreshToken, AppUser user, Tenant shop) {}

  /** A validated signup. The slug is null when it is to be derived from the shop name. */
  public record Signup(
      String shopName,
      String slug,
      String ownerName,
      String email,
      String password,
      ZoneId zone,
      Currency currency) {}

  public Session signup(Signup signup) {
    if (signup.slug() != null) {
      ShopService.requireAllowedSlug(signup.slug());
    }
    String hash = passwords.encode(signup.password());
    for (int attempt = 1; ; attempt++) {
      String slug = signup.slug() == null ? shops.deriveSlug(signup.shopName()) : signup.slug();
      try {
        return createShop(signup, slug, hash);
      } catch (RuntimeException e) {
        // Another signup took the derived address in the meantime: derive the next one.
        boolean derivedSlugTaken = signup.slug() == null && SqlErrors.violates(e, "uq_tenant_slug");
        if (!derivedSlugTaken || attempt == SLUG_ATTEMPTS) {
          throw e;
        }
      }
    }
  }

  private Session createShop(Signup signup, String slug, String passwordHash) {
    UUID tenantId = UUID.randomUUID();
    return TenantContext.call(
        tenantId,
        Actor.SYSTEM,
        () ->
            transactions.write(() -> {
              Tenant shop =
                  shops.create(tenantId, signup.shopName(), slug, signup.zone(), signup.currency());
              AppUser owner =
                  users.saveAndFlush(
                      AppUser.create(
                          signup.ownerName(),
                          signup.email(),
                          passwordHash,
                          Role.OWNER,
                          time.now()));
              return session(owner, shop, tokens.startSession(owner));
            }));
  }

  public Session login(String email, String password, String shopSlug) {
    List<Candidate> candidates = credentials.findCandidates(email, shopSlug, MAX_SHOPS_PER_EMAIL);
    if (candidates.isEmpty()) {
      passwords.matches(password, dummyHash);
      throw invalidCredentials();
    }
    List<Candidate> matching =
        candidates.stream()
            .filter(user -> passwords.matches(password, user.passwordHash()))
            .toList();
    if (matching.isEmpty()) {
      throw invalidCredentials();
    }
    if (matching.size() > 1) {
      throw new ProblemException(
              ErrorCode.SHOP_REQUIRED, "These credentials are valid in several shops.")
          .with(
              "shops",
              matching.stream()
                  .map(shop -> Map.of("slug", shop.shopSlug(), "name", shop.shopName()))
                  .toList());
    }
    Candidate user = matching.getFirst();
    return TenantContext.call(
        user.tenantId(),
        Actor.SYSTEM,
        () ->
            transactions.write(() -> {
              AppUser entity = users.findOneById(user.userId()).orElseThrow();
              return session(entity, shops.current(), tokens.startSession(entity));
            }));
  }

  public Session refresh(String refreshToken) {
    StoredToken token =
        credentials
            .findToken(TokenService.hash(refreshToken))
            .orElseThrow(AuthService::invalidRefreshToken);
    Session session =
        TenantContext.call(
            token.tenantId(),
            Actor.SYSTEM,
            () ->
                transactions.write(() -> {
                  AppUser user = users.findOneById(token.userId()).orElseThrow();
                  if (!user.isActive()) {
                    return null;
                  }
                  TokenService.RefreshToken next = tokens.rotate(token.id());
                  return next == null ? null : session(user, shops.current(), next);
                }));
    if (session == null) {
      throw invalidRefreshToken();
    }
    return session;
  }

  /** Ends the session of a token. An unknown token is ignored. */
  public void logout(String refreshToken) {
    credentials
        .findToken(TokenService.hash(refreshToken))
        .ifPresent(token ->
            TenantContext.run(
                token.tenantId(),
                Actor.SYSTEM,
                () ->
                    transactions.run(
                        () -> credentials.revokeFamily(token.familyId(), time.now()))));
  }

  private Session session(AppUser user, Tenant shop, TokenService.RefreshToken refreshToken) {
    return new Session(tokens.issueAccessToken(user), refreshToken, user, shop);
  }

  private static ProblemException invalidCredentials() {
    return new ProblemException(ErrorCode.INVALID_CREDENTIALS, "Check the email and the password.");
  }

  private static ProblemException invalidRefreshToken() {
    return new ProblemException(ErrorCode.REFRESH_TOKEN_INVALID, "Sign in again.");
  }
}
