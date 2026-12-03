package com.dsports.productadmin;

import com.dsports.productadmin.BulkProductService.Report;
import com.dsports.security.ratelimit.RateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/** Bulk add of draft products from a CSV file, for administrators and catalog managers. Thin: the rules are in {@link BulkProductCsv} and {@link BulkProductService}. */
@RestController
@RequestMapping(path = "/api/admin/catalog/products/bulk", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAnyRole('ADMIN', 'CATALOG_MANAGER')")
@Tag(name = "Product bulk add")
@SecurityRequirement(name = "bearer-jwt")
public class BulkProductController {

    static final int IMPORTS_PER_HOUR = 20;

    private final BulkProductService service;
    private final RateLimiter limiter;

    public BulkProductController(BulkProductService service, RateLimiter limiter) {
        this.service = service;
        this.limiter = limiter;
    }

    @GetMapping(path = "/template", produces = "text/csv")
    @Operation(summary = "The CSV template", description = "A header row with every column and one example row. Open it in a spreadsheet, replace the example, save as CSV UTF-8.")
    public Mono<ResponseEntity<byte[]>> template() {
        // A byte-order mark so a spreadsheet opens the file as UTF-8.
        var body = ("﻿" + BulkProductCsv.template()).getBytes(StandardCharsets.UTF_8);
        return Mono.just(ResponseEntity.ok()
            .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
            .header("X-Content-Type-Options", "nosniff")
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("dsports-products-template.csv").build().toString())
            .body(body));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Check a CSV file, or add its products as drafts",
        description = "With commit=false (the default) the file is only checked and every row is reported. With commit=true a file with no problems creates one DRAFT per row, all or none; "
            + "a file with any problem creates nothing. Up to 200 rows and 1 MB. Photos are added later in the wizard.")
    public Mono<Report> upload(Authentication authentication, @RequestParam(defaultValue = "false") boolean commit, @RequestPart("file") Mono<FilePart> file) {
        var actor = actor(authentication);
        var gate = commit ? limiter.tryAcquire("bulk-import:" + actor, IMPORTS_PER_HOUR, Duration.ofHours(1)) : Mono.just(new RateLimiter.Decision(true, 0));
        return gate.flatMap(decision -> {
            if (!decision.allowed()) {
                return Mono.<Report>error(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "You have imported many files in the last hour. Please try again later."));
            }
            return file.switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a CSV file.")))
                .flatMap(part -> DataBufferUtils.join(part.content(), BulkProductCsv.MAX_BYTES + 1).map(buffer -> {
                    try {
                        var bytes = new byte[buffer.readableByteCount()];
                        buffer.read(bytes);
                        return bytes;
                    } finally {
                        DataBufferUtils.release(buffer);
                    }
                }))
                .flatMap(bytes -> service.run(actor, bytes, commit))
                .onErrorMap(DataBufferLimitException.class, e -> new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "The file is larger than 1 MB. Split it into smaller files."));
        });
    }

    private static UUID actor(Authentication authentication) {
        if (authentication == null || authentication.getPrincipal() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not authenticated");
        }
        return UUID.fromString(authentication.getPrincipal().toString());
    }
}
