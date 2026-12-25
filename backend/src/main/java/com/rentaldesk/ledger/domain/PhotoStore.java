package com.rentaldesk.ledger.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Keeps photos. The database implementation can be replaced by object storage. */
public interface PhotoStore {

  /** The content of a photo with its type. */
  record Photo(String contentType, byte[] data) {}

  PhotoInfo save(String contentType, byte[] data, UUID uploadedBy, Instant now);

  Optional<Photo> load(UUID id);

  /** Deletes photos of the current shop that were never attached to a report. */
  int deleteUnattachedBefore(Instant limit);

  long usedBytes();

  /** Attaches photos to a report and returns how many were free to be attached. */
  int attach(UUID reportId, Collection<UUID> photoIds);

  List<PhotoInfo> ofReports(Collection<UUID> reportIds);
}
