package com.rentaldesk.customer.api;

import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.customer.domain.CustomerDetails;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CustomerInput(
    @NotNull @Size(min = 1, max = 120) String name,
    @Pattern(regexp = Texts.PHONE) String phone,
    @Pattern(regexp = Texts.EMAIL) @Size(max = 254) String email,
    @Size(max = 2000) String notes) {

  public CustomerInput {
    name = Texts.strip(name);
    phone = Texts.optional(phone);
    email = Texts.email(email);
    notes = Texts.optional(notes);
  }

  public CustomerDetails toDetails(String phoneField) {
    requirePhoneDigits(phoneField, phone);
    return new CustomerDetails(name, phone, email, notes);
  }

  /** The pattern alone would accept a phone number made of brackets and spaces. */
  public static void requirePhoneDigits(String field, String phone) {
    if (phone != null && Texts.phoneKey(phone) == null) {
      throw ProblemException.invalid(field, "must contain at least seven digits");
    }
  }
}
