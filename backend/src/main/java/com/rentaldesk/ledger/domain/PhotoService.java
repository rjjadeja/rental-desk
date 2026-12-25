package com.rentaldesk.ledger.domain;

import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.infra.TransactionRetry;
import com.rentaldesk.tenant.domain.ShopService;
import com.rentaldesk.tenant.domain.TenantContext;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PhotoService {

  private static final int MAX_BYTES = 1024 * 1024;
  private static final long QUOTA_BYTES = 50L * MAX_BYTES;
  private static final long DEMO_QUOTA_BYTES = 10L * MAX_BYTES;

  private final PhotoStore photos;
  private final ShopService shops;
  private final TransactionRetry transactions;
  private final TimeSource time;

  public PhotoInfo upload(byte[] data) {
    if (data.length > MAX_BYTES) {
      throw new ProblemException(ErrorCode.PAYLOAD_TOO_LARGE, "A photo is limited to 1 MB.");
    }
    String type =
        ImageType.detect(data)
            .orElseThrow(() ->
                new ProblemException(
                    ErrorCode.INVALID_IMAGE, "The content is not a JPEG, PNG or WebP image."));
    return transactions.write(() -> {
      long quota = shops.current().isDemo() ? DEMO_QUOTA_BYTES : QUOTA_BYTES;
      if (photos.usedBytes() + data.length > quota) {
        throw new ProblemException(
            ErrorCode.PHOTO_QUOTA_EXCEEDED, "The shop has no room for more photos.");
      }
      return photos.save(type, data, TenantContext.actor().userId(), time.now());
    });
  }

  public PhotoStore.Photo load(UUID id) {
    return photos.load(id).orElseThrow(ProblemException::notFound);
  }

  /** Recognises images by their first bytes, not by a file name or header. */
  static final class ImageType {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
    private static final byte[] WEBP = {'W', 'E', 'B', 'P'};
    private static final int WEBP_OFFSET = 8;

    private ImageType() {}

    static Optional<String> detect(byte[] data) {
      if (has(data, JPEG, 0)) {
        return Optional.of("image/jpeg");
      }
      if (has(data, PNG, 0)) {
        return Optional.of("image/png");
      }
      if (has(data, RIFF, 0) && has(data, WEBP, WEBP_OFFSET)) {
        return Optional.of("image/webp");
      }
      return Optional.empty();
    }

    private static boolean has(byte[] data, byte[] magic, int offset) {
      if (data.length < offset + magic.length) {
        return false;
      }
      for (int i = 0; i < magic.length; i++) {
        if (data[offset + i] != magic[i]) {
          return false;
        }
      }
      return true;
    }
  }
}
