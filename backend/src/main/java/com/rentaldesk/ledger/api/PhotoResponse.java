package com.rentaldesk.ledger.api;

import com.rentaldesk.ledger.domain.PhotoInfo;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(name = "Photo")
public record PhotoResponse(UUID id, String contentType, int byteSize, String url) {

  public static PhotoResponse of(PhotoInfo photo) {
    return new PhotoResponse(
        photo.id(), photo.contentType(), photo.byteSize(), "/api/v1/photos/" + photo.id());
  }
}
