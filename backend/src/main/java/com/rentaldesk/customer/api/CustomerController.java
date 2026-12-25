package com.rentaldesk.customer.api;

import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.customer.domain.Customer;
import com.rentaldesk.customer.domain.CustomerService;
import com.rentaldesk.customer.domain.CustomerSource;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
@Tag(name = "Customers")
class CustomerController {

  private static final String PHONE = "phone";

  private final CustomerService customers;

  @Schema(name = "Customer")
  record CustomerResponse(
      UUID id,
      String name,
      String phone,
      String email,
      String notes,
      CustomerSource source,
      Instant createdAt,
      Instant updatedAt) {

    static CustomerResponse of(Customer customer) {
      return new CustomerResponse(
          customer.getId(),
          customer.getName(),
          customer.getPhone(),
          customer.getEmail(),
          customer.getNotes(),
          customer.getSource(),
          customer.getCreatedAt(),
          customer.getUpdatedAt());
    }
  }

  @GetMapping
  @Operation(operationId = "listCustomers", summary = "List customers")
  PageResponse<CustomerResponse> list(
      @Valid @ParameterObject PageQuery page,
      @RequestParam(required = false) @Size(max = 120) String q) {
    return customers.list(q, page, CustomerResponse::of);
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(operationId = "createCustomer", summary = "Add a customer")
  CustomerResponse create(@Valid @RequestBody CustomerInput request) {
    return CustomerResponse.of(customers.create(request.toDetails(PHONE)));
  }

  @GetMapping("/{customerId}")
  @Operation(operationId = "getCustomer", summary = "Read a customer")
  CustomerResponse get(@PathVariable UUID customerId) {
    return CustomerResponse.of(customers.get(customerId));
  }

  @PutMapping("/{customerId}")
  @Operation(operationId = "updateCustomer", summary = "Replace a customer")
  CustomerResponse update(
      @PathVariable UUID customerId, @Valid @RequestBody CustomerInput request) {
    return CustomerResponse.of(customers.update(customerId, request.toDetails(PHONE)));
  }
}
