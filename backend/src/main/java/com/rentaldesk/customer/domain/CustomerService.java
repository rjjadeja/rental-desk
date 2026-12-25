package com.rentaldesk.customer.domain;

import com.rentaldesk.common.domain.PageQuery;
import com.rentaldesk.common.domain.PageResponse;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.Sql;
import com.rentaldesk.common.infra.TransactionRetry;
import com.rentaldesk.customer.infra.CustomerRepository;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CustomerService {

  private final CustomerRepository customers;
  private final TransactionRetry transactions;
  private final TimeSource time;

  public <T> PageResponse<T> list(String text, PageQuery page, Function<Customer, T> mapper) {
    return PageResponse.of(
        customers.search(
            Sql.contains(text == null ? "" : text), page.sortedBy(Sort.by("name", "id"))),
        page,
        mapper);
  }

  public Customer get(UUID id) {
    return customers.findOneById(id).orElseThrow(ProblemException::notFound);
  }

  public boolean exists(UUID id) {
    return customers.findOneById(id).isPresent();
  }

  public Customer create(CustomerDetails details) {
    return transactions.write(() -> add(details, CustomerSource.STAFF));
  }

  /** Adds a customer inside the transaction of a booking. */
  public Customer add(CustomerDetails details, CustomerSource source) {
    return customers.save(Customer.create(details, source, time.now()));
  }

  public Customer update(UUID id, CustomerDetails details) {
    return transactions.write(() -> {
      Customer customer = get(id);
      customer.apply(details, time.now());
      return customer;
    });
  }

  /** The most recently created customer with the same phone number, however it is written. */
  public Optional<Customer> findByPhone(String phone) {
    return Optional.ofNullable(Texts.phoneKey(phone))
        .flatMap(customers::findFirstByPhoneKeyOrderByCreatedAtDescIdDesc);
  }
}
