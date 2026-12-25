package com.rentaldesk.auth.domain;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.rentaldesk.auth.infra.CredentialRepository;
import com.rentaldesk.auth.infra.CredentialRepository.StoredToken;
import com.rentaldesk.common.domain.AppProperties;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.Hashes;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.tenant.domain.Actor;
import com.rentaldesk.tenant.domain.Role;
import com.rentaldesk.tenant.domain.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;

/** Issues and checks access tokens, and rotates refresh tokens. */
@Service
public class TokenService {

  public static final Duration ACCESS_LIFETIME = Duration.ofMinutes(15);

  private static final Duration REFRESH_LIFETIME = Duration.ofDays(7);
  private static final Duration SESSION_LIFETIME = Duration.ofDays(30);
  private static final Duration REUSE_TOLERANCE = Duration.ofSeconds(10);
  private static final int TOKEN_BYTES = 32;
  private static final String ISSUER = "rental-desk";
  private static final String TENANT_CLAIM = "tid";
  private static final String ROLE_CLAIM = "role";

  private final SecureRandom random = new SecureRandom();
  private final CredentialRepository credentials;
  private final TimeSource time;
  private final JwtEncoder encoder;
  private final NimbusJwtDecoder decoder;

  public TokenService(CredentialRepository credentials, TimeSource time, AppProperties properties) {
    this.credentials = credentials;
    this.time = time;
    SecretKey key =
        new SecretKeySpec(properties.jwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
    this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    // The expiry is checked in verify, against the clock of the application and with its own code.
    this.decoder.setJwtValidator(token -> OAuth2TokenValidatorResult.success());
  }

  /** The shop and user a genuine access token stands for. */
  public record Identity(UUID tenantId, Actor actor) {}

  /** A new refresh token. The value itself is never stored. */
  public record RefreshToken(String value, long expiresInSeconds) {}

  public String issueAccessToken(AppUser user) {
    Instant now = time.now();
    JwtClaimsSet claims =
        JwtClaimsSet.builder()
            .issuer(ISSUER)
            .subject(user.getId().toString())
            .claim(TENANT_CLAIM, user.getTenantId().toString())
            .claim(ROLE_CLAIM, user.getRole().name())
            .issuedAt(now)
            .expiresAt(now.plus(ACCESS_LIFETIME))
            .id(UUID.randomUUID().toString())
            .build();
    JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
    return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
  }

  public Identity verify(String accessToken) {
    Jwt token;
    Identity identity;
    try {
      token = decoder.decode(accessToken);
      if (!ISSUER.equals(token.getClaimAsString("iss")) || token.getExpiresAt() == null) {
        throw unauthenticated();
      }
      identity =
          new Identity(
              UUID.fromString(token.getClaimAsString(TENANT_CLAIM)),
              Actor.user(
                  UUID.fromString(token.getSubject()),
                  Role.valueOf(token.getClaimAsString(ROLE_CLAIM))));
    } catch (JwtException | IllegalArgumentException | NullPointerException e) {
      throw unauthenticated();
    }
    if (!time.now().isBefore(token.getExpiresAt())) {
      throw new ProblemException(ErrorCode.TOKEN_EXPIRED, "Refresh the session and try again.");
    }
    return identity;
  }

  static ProblemException unauthenticated() {
    return new ProblemException(ErrorCode.UNAUTHENTICATED, "Send a valid bearer token.");
  }

  /** Starts a session. Must run in a transaction. */
  public RefreshToken startSession(AppUser user) {
    return issue(user.getId(), UUID.randomUUID(), time.now().plus(SESSION_LIFETIME));
  }

  /**
   * Exchanges a token inside a transaction. Returns null when the token is refused; the caller
   * commits before it answers, because the revocation of a stolen session must be saved.
   */
  RefreshToken rotate(UUID tokenId) {
    Instant now = time.now();
    StoredToken token = credentials.lockToken(tokenId);
    if (token.revokedAt() != null
        || !now.isBefore(token.expiresAt())
        || !now.isBefore(token.familyExpiresAt())) {
      return null;
    }
    if (token.rotatedAt() == null) {
      credentials.markRotated(token.id(), now);
    } else if (now.isAfter(token.rotatedAt().plus(REUSE_TOLERANCE))) {
      credentials.revokeFamily(token.familyId(), now);
      return null;
    }
    return issue(token.userId(), token.familyId(), token.familyExpiresAt());
  }

  static String hash(String token) {
    return Hashes.sha256(token);
  }

  private RefreshToken issue(UUID userId, UUID familyId, Instant familyExpiresAt) {
    byte[] bytes = new byte[TOKEN_BYTES];
    random.nextBytes(bytes);
    String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    Instant now = time.now();
    Instant expiresAt = now.plus(REFRESH_LIFETIME);
    if (expiresAt.isAfter(familyExpiresAt)) {
      expiresAt = familyExpiresAt;
    }
    StoredToken token =
        new StoredToken(
            UUID.randomUUID(),
            TenantContext.tenantId(),
            userId,
            familyId,
            expiresAt,
            familyExpiresAt,
            null,
            null);
    credentials.insertToken(token, hash(value), now);
    return new RefreshToken(value, Duration.between(now, expiresAt).toSeconds());
  }
}
