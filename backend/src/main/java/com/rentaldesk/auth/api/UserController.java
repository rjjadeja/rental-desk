package com.rentaldesk.auth.api;

import com.rentaldesk.auth.domain.UserService;
import com.rentaldesk.common.api.OwnerOnly;
import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.tenant.domain.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
@Tag(name = "Users")
class UserController {

  private final UserService users;

  record UserCreate(
      @NotNull @Size(min = 1, max = 120) String name,
      @NotNull @Pattern(regexp = Texts.EMAIL) @Size(max = 254) String email,
      @NotNull @PasswordFormat String password,
      @NotNull Role role) {

    UserCreate {
      name = Texts.strip(name);
      email = Texts.email(email);
    }
  }

  record UserUpdate(
      @Size(min = 1, max = 120) String name,
      Role role,
      Boolean active,
      @PasswordFormat String password) {

    UserUpdate {
      name = Texts.strip(name);
    }

    UserService.Change toChange() {
      if (name == null && role == null && active == null && password == null) {
        throw ProblemException.invalid("body", "must contain at least one change");
      }
      return new UserService.Change(name, role, active, password);
    }
  }

  @OwnerOnly
  @GetMapping
  @Operation(operationId = "listUsers", summary = "List users")
  PageResponse<UserResponse> list(@Valid @ParameterObject PageQuery page) {
    return users.list(page, UserResponse::of);
  }

  @OwnerOnly
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(operationId = "createUser", summary = "Add a user")
  UserResponse create(@Valid @RequestBody UserCreate request) {
    return UserResponse.of(
        users.create(request.name(), request.email(), request.password(), request.role()));
  }

  @OwnerOnly
  @PatchMapping("/{userId}")
  @Operation(operationId = "updateUser", summary = "Change or deactivate a user")
  UserResponse update(@PathVariable UUID userId, @Valid @RequestBody UserUpdate request) {
    return UserResponse.of(users.update(userId, request.toChange()));
  }
}
