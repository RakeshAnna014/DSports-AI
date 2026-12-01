package com.dsports.productadmin;

import com.dsports.catalog.media.ImageProcessor;
import com.dsports.catalog.media.ProductMediaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

/**
 * Public, read-only delivery of product pictures. A picture is addressed only by its random id and a size name, never by a path, so there
 * is nothing to traverse: anything that is not a UUID and one of the three size names is a 404.
 */
@RestController
@RequestMapping("/api/media")
@Tag(name = "Product pictures")
public class PublicMediaController {

    private final ProductMediaService service;

    public PublicMediaController(ProductMediaService service) {
        this.service = service;
    }

    @GetMapping("/{id}")
    @Operation(summary = "A product picture (full size)")
    public Mono<ResponseEntity<byte[]>> full(@PathVariable String id) {
        return serve(id, "full");
    }

    @GetMapping("/{id}/{size}")
    @Operation(summary = "A product picture in one size", description = "size is thumb, card or full. Cached for a year: a picture never changes under its id.")
    public Mono<ResponseEntity<byte[]>> serve(@PathVariable String id, @PathVariable String size) {
        var uuid = parse(id);
        var wanted = size(size);
        return service.serve(uuid, wanted)
            .map(s -> ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(s.contentType()))
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", "inline")
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .eTag("\"" + uuid + "-" + wanted.name().toLowerCase(Locale.ROOT) + "\"")
                .body(s.bytes()))
            .switchIfEmpty(Mono.error(notFound()));
    }

    private static UUID parse(String id) {
        if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw notFound();
        }
        return UUID.fromString(id);
    }

    private static ImageProcessor.Size size(String size) {
        return switch (size) {
            case "thumb" -> ImageProcessor.Size.THUMB;
            case "card" -> ImageProcessor.Size.CARD;
            case "full" -> ImageProcessor.Size.FULL;
            default -> throw notFound();
        };
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Picture not found.");
    }
}
