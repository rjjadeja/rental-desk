package com.rentaldesk.ledger.api;

import com.rentaldesk.ledger.domain.PhotoService;
import com.rentaldesk.ledger.domain.PhotoStore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/photos")
@RequiredArgsConstructor
@Tag(name = "Ledger")
class PhotoController {

  private final PhotoService photos;

  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(operationId = "uploadPhoto", summary = "Upload a damage photo")
  PhotoResponse upload(@RequestPart MultipartFile file) throws IOException {
    return PhotoResponse.of(photos.upload(file.getBytes()));
  }

  @GetMapping("/{photoId}")
  @Operation(operationId = "getPhoto", summary = "Read a photo")
  ResponseEntity<byte[]> get(@PathVariable UUID photoId) {
    PhotoStore.Photo photo = photos.load(photoId);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(photo.contentType()))
        .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
        .body(photo.data());
  }
}
