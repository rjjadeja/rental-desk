package com.rentaldesk.common.domain;

import java.util.Locale;

/** Stable error codes of the API with their HTTP status and title. */
public enum ErrorCode {
  VALIDATION_FAILED(400, "The request is not valid"),
  MALFORMED_REQUEST(400, "The request body cannot be read"),
  IDEMPOTENCY_KEY_REQUIRED(400, "A valid Idempotency-Key header is required"),
  UNAUTHENTICATED(401, "Sign in first"),
  TOKEN_EXPIRED(401, "The access token has expired"),
  INVALID_CREDENTIALS(401, "Email or password is wrong"),
  REFRESH_TOKEN_INVALID(401, "The session has ended"),
  FORBIDDEN(403, "Your role does not allow this"),
  DEMO_RESTRICTED(403, "Not available in the demo shop"),
  NOT_FOUND(404, "Not found"),
  SHOP_REQUIRED(409, "Choose a shop"),
  SLUG_TAKEN(409, "The shop address is taken"),
  EMAIL_TAKEN(409, "The email is taken"),
  LAST_OWNER(409, "The shop needs an active owner"),
  ITEM_NAME_TAKEN(409, "The item name is taken"),
  UNIT_TAG_TAKEN(409, "The unit tag is taken"),
  HAS_ACTIVE_RESERVATIONS(409, "There are current or future reservations"),
  QUANTITY_BELOW_RESERVED(409, "The quantity is lower than what is reserved"),
  ITEM_INACTIVE(409, "An item is no longer offered"),
  RESERVATION_CONFLICT(409, "Not available for these dates"),
  INVALID_TRANSITION(409, "The booking status does not allow this step"),
  ACTION_NOT_ALLOWED_IN_STATUS(409, "The booking status does not allow this action"),
  QUOTE_EXPIRED(409, "The quote has expired"),
  HOLD_EXPIRED(409, "The hold has expired"),
  STALE_VERSION(409, "Changed by someone else"),
  DEPOSIT_NOT_COLLECTED(409, "The deposit is not complete"),
  RENTAL_PERIOD_ENDED(409, "The rental period has ended"),
  ITEMS_NOT_RETURNED(409, "Items are still out"),
  UNIT_NEEDS_REPAIR(409, "A unit needs repair"),
  BALANCE_OUTSTANDING(409, "Money is still owed"),
  PHOTO_QUOTA_EXCEEDED(409, "The photo storage is full"),
  PAYLOAD_TOO_LARGE(413, "The request is too large"),
  UNSUPPORTED_MEDIA_TYPE(415, "The content type is not supported"),
  INVALID_PERIOD(422, "The period is not valid"),
  START_IN_PAST(422, "The start is in the past"),
  UNKNOWN_REFERENCE(422, "A referenced record does not exist"),
  DUPLICATE_ITEM(422, "An item appears more than once"),
  QUANTITY_EXCEEDS_STOCK(422, "The quantity is larger than the stock"),
  UNIT_SELECTION_INVALID(422, "The chosen units do not fit"),
  ITEM_KIND_MISMATCH(422, "This does not fit the kind of item"),
  AMOUNT_TOO_LARGE(422, "An amount is too large"),
  ADVANCE_OUT_OF_RANGE(422, "The advance is out of range"),
  PAYMENT_EXCEEDS_DUE(422, "The payment is larger than what is due"),
  REFUND_EXCEEDS_PAID(422, "The refund is larger than what was paid"),
  PAYMENT_METHOD_REQUIRED(422, "A payment method is required"),
  INVALID_RETURN_TIME(422, "The return time is not valid"),
  INVALID_LATE_FEE_OVERRIDE(422, "The late fee override is too high"),
  INVALID_IMAGE(422, "The file is not a supported image"),
  PHOTO_NOT_USABLE(422, "A photo cannot be used"),
  IDEMPOTENCY_KEY_REUSED(422, "The Idempotency-Key was used for another request"),
  RATE_LIMITED(429, "Too many requests"),
  INTERNAL_ERROR(500, "Unexpected error"),
  LOCK_TIMEOUT(503, "Busy, try again");

  private final int status;
  private final String title;

  ErrorCode(int status, String title) {
    this.status = status;
    this.title = title;
  }

  public int status() {
    return status;
  }

  public String title() {
    return title;
  }

  public String type() {
    return "urn:rental-desk:problem:" + name().toLowerCase(Locale.ROOT).replace('_', '-');
  }
}
