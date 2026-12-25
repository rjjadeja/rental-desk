package com.rentaldesk.auth.domain;

import com.rentaldesk.auth.infra.AppUserRepository;
import com.rentaldesk.auth.infra.CredentialRepository;
import com.rentaldesk.common.domain.AuditAction;
import com.rentaldesk.common.domain.AuditService;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.TransactionRetry;
import com.rentaldesk.demo.domain.DemoShop;
import com.rentaldesk.tenant.domain.Role;
import com.rentaldesk.tenant.domain.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UserService {

  private final AppUserRepository users;
  private final CredentialRepository credentials;
  private final PasswordEncoder passwords;
  private final TransactionRetry transactions;
  private final AuditService audit;
  private final TimeSource time;

  /** Changes to a user. Null means unchanged. */
  public record Change(String name, Role role, Boolean active, String password) {}

  public AppUser get(UUID id) {
    return users.findOneById(id).orElseThrow(ProblemException::notFound);
  }

  public <T> PageResponse<T> list(PageQuery page, Function<AppUser, T> mapper) {
    return PageResponse.of(users.findAll(page.sortedBy(Sort.by("name", "id"))), page, mapper);
  }

  public AppUser create(String name, String email, String password, Role role) {
    String hash = passwords.encode(password);
    return transactions.write(() -> {
      AppUser user = users.saveAndFlush(AppUser.create(name, email, hash, role, time.now()));
      audit.record(AuditAction.USER_CREATED, AuditService.USER, user.getId(), Map.of("role", role));
      return user;
    });
  }

  public AppUser update(UUID id, Change change) {
    if (DemoShop.isSeededUser(TenantContext.tenantId(), id)) {
      throw new ProblemException(
          ErrorCode.DEMO_RESTRICTED, "The users of the demo shop cannot be changed.");
    }
    String hash = change.password() == null ? null : passwords.encode(change.password());
    return transactions.write(() -> {
      List<UUID> owners = credentials.lockActiveOwners();
      AppUser user = get(id);
      user.change(change.name(), change.role(), change.active(), hash, time.now());
      if (owners.equals(List.of(id)) && !user.isActiveOwner()) {
        throw new ProblemException(
            ErrorCode.LAST_OWNER, "Make another active user an owner first.");
      }
      if (hash != null || !user.isActive()) {
        credentials.revokeUser(id, time.now());
      }
      audit.record(
          AuditAction.USER_UPDATED,
          AuditService.USER,
          id,
          Map.of(
              "role", user.getRole(),
              "active", user.isActive(),
              "passwordChanged", hash != null));
      return user;
    });
  }
}
