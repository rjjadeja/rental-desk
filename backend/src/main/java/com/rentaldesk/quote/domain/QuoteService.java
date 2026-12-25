package com.rentaldesk.quote.domain;

import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.availability.domain.ReservationService;
import com.rentaldesk.availability.domain.StockConflict;
import com.rentaldesk.booking.domain.Booking;
import com.rentaldesk.booking.domain.BookingReference;
import com.rentaldesk.booking.domain.BookingService;
import com.rentaldesk.booking.domain.BookingService.Estimate;
import com.rentaldesk.booking.domain.BookingSource;
import com.rentaldesk.booking.domain.BookingStock;
import com.rentaldesk.booking.domain.NewBooking;
import com.rentaldesk.booking.domain.NewBooking.LineRequest;
import com.rentaldesk.booking.domain.Quote;
import com.rentaldesk.common.domain.FieldError;
import com.rentaldesk.customer.domain.Customer;
import com.rentaldesk.customer.domain.CustomerDetails;
import com.rentaldesk.customer.domain.CustomerService;
import com.rentaldesk.quote.infra.EnquiryRepository;
import com.rentaldesk.quote.infra.EnquiryRepository.Enquiry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Quotes from an enquiry and requests from the public shop page. Neither reserves anything. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class QuoteService {

  private final EnquiryRepository enquiries;
  private final BookingService bookings;
  private final BookingStock stock;
  private final CustomerService customers;

  /** A request that a customer sends from the shop page. */
  public record PublicRequest(
      CustomerDetails customer,
      RentalPeriod period,
      List<LineRequest> lines,
      String message,
      String idempotencyKey) {}

  /** What the customer gets back. */
  public record Receipt(String reference, Estimate estimate) {}

  /** Creates a quote. Text and parsed data of the enquiry are copied, as enquiries are deleted. */
  public Booking create(NewBooking request, UUID enquiryId) {
    if (enquiryId == null) {
      return bookings.createQuote(request, Quote.Origin.NONE, List.of());
    }
    Optional<Enquiry> enquiry = enquiries.find(enquiryId);
    return bookings.createQuote(
        request,
        enquiry
            .map(found -> new Quote.Origin(found.sourceText(), found.parsedJson(), found.aiUsed()))
            .orElse(Quote.Origin.NONE),
        enquiry.isPresent() ? List.of() : List.of(new FieldError("enquiryId", "is unknown")));
  }

  /** Stores a request as a quote for the shop, unless something is already taken. */
  public Receipt request(PublicRequest request) {
    Estimate estimate = checked(request);
    CustomerDetails details = request.customer();
    Optional<Customer> known = customers.findByPhone(details.phone());
    NewBooking booking =
        new NewBooking(
            BookingSource.PUBLIC,
            known.map(Customer::getId).orElse(null),
            known.isPresent() ? null : details,
            request.period(),
            request.lines(),
            known
                .filter(customer -> !customer.getName().equalsIgnoreCase(details.name()))
                .map(customer -> "Requested by: " + details.name())
                .orElse(null),
            request.idempotencyKey());
    Booking created =
        bookings.createQuote(booking, new Quote.Origin(request.message(), null, false), List.of());
    return new Receipt(created.getReference(), estimate);
  }

  /** Answers a robot exactly like a customer, but stores nothing. */
  @Transactional(readOnly = true)
  public Receipt pretend(PublicRequest request) {
    return new Receipt(BookingReference.random(), checked(request));
  }

  private Estimate checked(PublicRequest request) {
    Estimate estimate = bookings.estimate(request.period(), request.lines());
    List<StockConflict> conflicts = stock.conflictsOf(request.lines(), request.period());
    if (!conflicts.isEmpty()) {
      throw ReservationService.conflict(conflicts);
    }
    return estimate;
  }
}
