package com.dsports.productadmin;

import com.dsports.productadmin.BulkProductCsv.Catalogue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Adds many products from a CSV file, as DRAFTS only (nothing is published, and photos are added later in the wizard).
 * The file is always checked in full first. A file with any problem creates nothing; a clean file creates every row in ONE transaction,
 * so there is never a half-imported file. Each product goes through the same wizard service as a single product (price, starting stock and audit included).
 */
public class BulkProductService {

    private static final Logger log = LoggerFactory.getLogger(BulkProductService.class);

    private final DatabaseClient db;
    private final ProductWizardService wizard;
    private final TransactionalOperator tx;

    public BulkProductService(DatabaseClient db, ProductWizardService wizard, TransactionalOperator tx) {
        this.db = db;
        this.wizard = wizard;
        this.tx = tx;
    }

    public record RowReport(int row, String name, String status, List<String> problems, UUID productId) {
    }

    /** {@code created} is the number of drafts made (0 unless the file was clean and {@code commit} was asked for). */
    public record Report(boolean committed, int created, int okRows, int problemRows, List<String> fileProblems, List<RowReport> rows) {
    }

    public Mono<Report> run(UUID actor, byte[] csv, boolean commit) {
        return catalogue().flatMap(catalogue -> {
            var result = BulkProductCsv.check(csv, catalogue);
            int ok = (int) result.rows().stream().filter(BulkProductCsv.Row::ok).count();
            int bad = result.rows().size() - ok;
            if (!commit || !result.ok()) {
                var rows = result.rows().stream().map(r -> new RowReport(r.number(), r.name(), r.ok() ? "OK" : "PROBLEM", r.problems(), null)).toList();
                return Mono.just(new Report(false, 0, ok, bad, result.fileProblems(), rows));
            }
            return tx.transactional(Flux.fromIterable(result.rows()).concatMap(row ->
                    wizard.createDraft(actor, row.product())
                        .flatMap(created -> (row.searchWords().isEmpty() ? Mono.<List<String>>empty() : wizard.replaceTags(actor, created.product().id(), row.searchWords()))
                            .then(Mono.just(new RowReport(row.number(), row.name(), "CREATED", List.of(), created.product().id())))))
                .collectList())
                .map(rows -> {
                    log.info("Bulk product import: {} draft(s) created", rows.size());
                    return new Report(true, rows.size(), ok, 0, List.of(), rows);
                });
        });
    }

    private Mono<Catalogue> catalogue() {
        return Mono.zip(names("SELECT id, name FROM brands WHERE status = 'ACTIVE'"), names("SELECT id, name FROM sports WHERE status = 'ACTIVE'"),
            names("SELECT id, name FROM categories WHERE status = 'ACTIVE'"),
            db.sql("SELECT lower(sku) AS sku FROM products").map((r, m) -> r.get("sku", String.class)).all().collect(HashSet<String>::new, HashSet::add))
            .map(t -> new Catalogue(t.getT1(), t.getT2(), t.getT3(), t.getT4()));
    }

    private Mono<Map<String, UUID>> names(String sql) {
        return db.sql(sql).map((r, m) -> Map.entry(r.get("name", String.class).strip().toLowerCase(Locale.ROOT), r.get("id", UUID.class))).all()
            .collect(HashMap<String, UUID>::new, (map, e) -> map.putIfAbsent(e.getKey(), e.getValue())).map(m -> (Map<String, UUID>) m);
    }
}
