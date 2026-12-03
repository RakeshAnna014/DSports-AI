package com.dsports.productadmin;

import com.dsports.catalog.media.ImageProcessor;
import com.dsports.catalog.media.MediaRejectedException;
import com.dsports.catalog.media.ProductMedia;
import com.dsports.catalog.media.ProductMedia.Scope;
import com.dsports.catalog.media.ProductMediaService;
import com.dsports.security.ratelimit.RateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.core.codec.DecodingException;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** Photo upload and management for administrators and catalog managers. Thin: the rules are in {@link ProductMediaService}. */
@RestController
@RequestMapping(path = "/api/admin/catalog/products/{productId}/media", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAnyRole('ADMIN', 'CATALOG_MANAGER')")
@Tag(name = "Product photos")
@SecurityRequirement(name = "bearer-jwt")
public class ProductMediaController {

    static final int UPLOADS_PER_HOUR = 60;
    private static final long MAX_REQUEST_BYTES = ImageProcessor.MAX_BYTES + 256L * 1024;

    private final ProductMediaService service;
    private final RateLimiter limiter;

    public ProductMediaController(ProductMediaService service, RateLimiter limiter) {
        this.service = service;
        this.limiter = limiter;
    }

    public record PhotoView(UUID id, String scope, String altText, boolean main, int displayOrder, int width, int height,
                            String thumbUrl, String cardUrl, String fullUrl) {
        static PhotoView of(ProductMedia m) {
            var base = "/api/media/" + m.id();
            return new PhotoView(m.id(), m.scope().name(), m.altText(), m.main(), m.displayOrder(), m.width(), m.height(),
                base + "/thumb", base + "/card", base + "/full");
        }
    }

    public record PhotosView(List<PhotoView> shared, List<PhotoView> own) {
    }

    public record UpdateRequest(@Size(max = 200) String altText, Boolean main) {
    }

    public record OrderRequest(@NotNull List<UUID> ids) {
    }

    @GetMapping
    @Operation(summary = "Photos of a product", description = "'shared' photos show for every size/weight/colour of the product; 'own' photos replace them for this one only.")
    public Mono<PhotosView> list(@PathVariable UUID productId) {
        return service.photos(productId).map(p -> new PhotosView(p.shared().stream().map(PhotoView::of).toList(), p.own().stream().map(PhotoView::of).toList()))
            .onErrorMap(ProductMediaController::friendly);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Upload a photo",
        description = "JPEG or PNG, up to 5 MB and 6000 x 6000 pixels, at most 8 per product. The file is checked by its content, re-encoded without hidden camera/location data and stored in three sizes. 60 uploads per user per hour.")
    public Mono<PhotoView> upload(Authentication authentication, @PathVariable UUID productId,
                                  @RequestParam(defaultValue = "FAMILY") Scope scope,
                                  @RequestHeader(value = HttpHeaders.CONTENT_LENGTH, defaultValue = "0") long contentLength,
                                  @RequestPart("file") Mono<FilePart> file,
                                  @RequestPart(value = "alt", required = false) String alt) {
        var actor = actor(authentication);
        return limiter.tryAcquire("media-upload:" + actor, UPLOADS_PER_HOUR, Duration.ofHours(1)).flatMap(decision -> {
            if (!decision.allowed()) {
                return Mono.<PhotoView>error(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "You have uploaded a lot of photos in the last hour. Please try again in about " + Math.max(1, decision.retryAfterSeconds() / 60) + " minutes."));
            }
            if (contentLength > MAX_REQUEST_BYTES) {
                return Mono.<PhotoView>error(new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "That photo is larger than 5 MB. Please choose a smaller one."));
            }
            return file.switchIfEmpty(Mono.error(new MediaRejectedException("Choose a photo to upload.")))
                .flatMap(part -> DataBufferUtils.join(part.content(), ImageProcessor.MAX_BYTES + 1).map(buffer -> {
                    try {
                        var bytes = new byte[buffer.readableByteCount()];
                        buffer.read(bytes);
                        return bytes;
                    } finally {
                        DataBufferUtils.release(buffer);
                    }
                }))
                .flatMap(bytes -> service.upload(actor, productId, scope, bytes, alt))
                .map(PhotoView::of)
                .onErrorMap(ProductMediaController::friendly);
        });
    }

    @PatchMapping("/{mediaId}")
    @Operation(summary = "Change a photo's description or make it the main photo")
    public Mono<PhotoView> update(Authentication authentication, @PathVariable UUID productId, @PathVariable UUID mediaId, @Valid @RequestBody UpdateRequest r) {
        return service.update(actor(authentication), productId, mediaId, r.altText(), r.main()).map(PhotoView::of).onErrorMap(ProductMediaController::friendly);
    }

    @PutMapping("/order")
    @Operation(summary = "Set the order of the photos", description = "List every photo of the chosen set (shared or own) once, in the wanted order.")
    public Mono<List<PhotoView>> reorder(Authentication authentication, @PathVariable UUID productId, @RequestParam(defaultValue = "FAMILY") Scope scope, @Valid @RequestBody OrderRequest r) {
        return service.reorder(actor(authentication), productId, scope, r.ids()).map(l -> l.stream().map(PhotoView::of).toList()).onErrorMap(ProductMediaController::friendly);
    }

    @DeleteMapping("/{mediaId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a photo")
    public Mono<Void> delete(Authentication authentication, @PathVariable UUID productId, @PathVariable UUID mediaId) {
        return service.delete(actor(authentication), productId, mediaId).onErrorMap(ProductMediaController::friendly);
    }

    static Throwable friendly(Throwable e) {
        if (e instanceof MediaRejectedException r) {
            return new ResponseStatusException(HttpStatus.BAD_REQUEST, r.getMessage());
        }
        if (e instanceof ProductMediaService.MediaNotFoundException n) {
            return new ResponseStatusException(HttpStatus.NOT_FOUND, n.getMessage());
        }
        if (e instanceof ProductMediaService.MediaBusyException b) {
            return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, b.getMessage());
        }
        if (e instanceof DataBufferLimitException || e instanceof DecodingException && e.getCause() instanceof DataBufferLimitException) {
            return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "That photo is larger than 5 MB. Please choose a smaller one.");
        }
        return e;
    }

    private static UUID actor(Authentication authentication) {
        if (authentication == null || authentication.getPrincipal() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not authenticated");
        }
        return UUID.fromString(authentication.getPrincipal().toString());
    }
}
