package com.rentaldesk.quote.api;

import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.quote.domain.EnquiryResult;
import com.rentaldesk.quote.domain.EnquiryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/enquiries")
@RequiredArgsConstructor
@Tag(name = "Enquiries")
class EnquiryController {

  private final EnquiryService enquiries;

  record EnquiryParseRequest(@NotNull @Size(min = 3, max = 2000) String text) {

    EnquiryParseRequest {
      text = Texts.strip(text);
    }
  }

  @PostMapping("/parse")
  @Operation(operationId = "parseEnquiry", summary = "Read a pasted enquiry")
  EnquiryResult parse(@Valid @RequestBody EnquiryParseRequest request) {
    return enquiries.parse(request.text());
  }
}
