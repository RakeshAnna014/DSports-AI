package com.dsports.productadmin;

import com.dsports.productadmin.ProductWizardService.NewProduct;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The bulk-add CSV: the template, and the row-by-row checks. Pure (no database, no network), so every rule is testable on its own.
 * Every problem is written for the person who made the file: which row, which column, what to do. A row is only ever turned into a DRAFT product.
 */
final class BulkProductCsv {

    static final int MAX_ROWS = 200;
    static final int MAX_BYTES = 1024 * 1024;
    static final List<String> COLUMNS = List.of("name", "description", "sport", "category", "brand", "selling_price", "mrp", "starting_stock", "variant_label", "sku", "search_words");
    private static final List<String> REQUIRED = List.of("name", "sport", "category", "brand", "selling_price", "mrp", "starting_stock");
    private static final Pattern MONEY = Pattern.compile("[0-9]{1,7}(\\.[0-9]{1,2})?");
    private static final Pattern SKU = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,49}");
    private static final BigDecimal MAX_PRICE = new BigDecimal("9999999.99");

    private BulkProductCsv() {
    }

    /** What the file is checked against: the catalogue's names (lower case) and the SKUs already in use (lower case). */
    record Catalogue(Map<String, UUID> brands, Map<String, UUID> sports, Map<String, UUID> categories, Set<String> takenSkus) {
    }

    /** One data row: its number in the spreadsheet (the header is row 1), what it would create, the search words, and what is wrong with it. */
    record Row(int number, String name, NewProduct product, List<String> searchWords, List<String> problems) {
        boolean ok() {
            return problems.isEmpty();
        }
    }

    record Result(List<String> fileProblems, List<Row> rows) {
        boolean ok() {
            return fileProblems.isEmpty() && rows.stream().allMatch(Row::ok);
        }
    }

    static String template() {
        return String.join(",", COLUMNS) + "\r\n"
            + "\"Example bat (delete this row)\",\"Light, well balanced English willow bat.\",Cricket,Bat,SG,4499,4999,10,Size 5,,\"club cricket; adult\"\r\n";
    }

    static Result check(byte[] csv, Catalogue catalogue) {
        if (csv == null || csv.length == 0) {
            return new Result(List.of("The file is empty."), List.of());
        }
        if (csv.length > MAX_BYTES) {
            return new Result(List.of("The file is larger than 1 MB. Split it into smaller files."), List.of());
        }
        List<List<String>> cells;
        try {
            cells = CsvReader.read(csv);
        } catch (CsvReader.CsvException e) {
            return new Result(List.of(e.getMessage()), List.of());
        }
        if (cells.isEmpty()) {
            return new Result(List.of("The file has no rows."), List.of());
        }
        var header = new HashMap<String, Integer>();
        var fileProblems = new ArrayList<String>();
        for (int i = 0; i < cells.get(0).size(); i++) {
            var name = cells.get(0).get(i).strip().toLowerCase(Locale.ROOT).replace(' ', '_');
            if (!name.isEmpty() && header.putIfAbsent(name, i) != null) {
                fileProblems.add("The column \"" + name + "\" appears twice in the first row.");
            }
        }
        for (var required : REQUIRED) {
            if (!header.containsKey(required)) {
                fileProblems.add("The first row must have a column called \"" + required + "\". Download the template to see all columns.");
            }
        }
        if (cells.size() == 1) {
            fileProblems.add("The file has a header row but no products below it.");
        }
        if (cells.size() - 1 > MAX_ROWS) {
            fileProblems.add("The file has " + (cells.size() - 1) + " products. Please add at most " + MAX_ROWS + " at a time.");
        }
        if (!fileProblems.isEmpty()) {
            return new Result(fileProblems, List.of());
        }

        var rows = new ArrayList<Row>();
        var seenSkus = new HashSet<String>();
        var seenNames = new HashSet<String>();
        for (int r = 1; r < cells.size(); r++) {
            rows.add(checkRow(r + 1, cells.get(r), cells.get(0).size(), header, catalogue, seenSkus, seenNames));
        }
        return new Result(List.of(), rows);
    }

    private static Row checkRow(int number, List<String> cells, int headerWidth, Map<String, Integer> header, Catalogue catalogue, Set<String> seenSkus, Set<String> seenNames) {
        var problems = new ArrayList<String>();
        java.util.function.Function<String, String> get = column -> {
            var at = header.get(column);
            return at == null || at >= cells.size() ? "" : cells.get(at).strip();
        };
        if (cells.size() > headerWidth && cells.subList(headerWidth, cells.size()).stream().anyMatch(c -> !c.isBlank())) {
            problems.add("This row has more values than the header has columns. Check for a comma inside a value that is not in quotes.");
        }

        var name = get.apply("name");
        var description = get.apply("description");
        var variant = get.apply("variant_label");
        var sku = get.apply("sku");
        text(problems, "name", name, true, 200);
        text(problems, "description", description, false, 2000);
        text(problems, "variant_label", variant, false, 40);

        var brand = lookup(problems, "brand", get.apply("brand"), catalogue.brands());
        var sport = lookup(problems, "sport", get.apply("sport"), catalogue.sports());
        var category = lookup(problems, "category", get.apply("category"), catalogue.categories());

        var selling = money(problems, "selling_price", get.apply("selling_price"));
        var mrp = money(problems, "mrp", get.apply("mrp"));
        if (selling != null && selling.signum() <= 0) {
            problems.add("selling_price: the price must be more than zero.");
        }
        if (selling != null && mrp != null && mrp.compareTo(selling) < 0) {
            problems.add("mrp: the MRP cannot be lower than the selling price.");
        }

        Integer stock = null;
        var stockText = get.apply("starting_stock");
        if (stockText.isEmpty()) {
            problems.add("starting_stock: enter how many you have (0 if none).");
        } else if (!stockText.matches("[0-9]{1,6}") || Integer.parseInt(stockText) > ProductWizardService.MAX_STARTING_STOCK) {
            problems.add("starting_stock: use a whole number from 0 to " + ProductWizardService.MAX_STARTING_STOCK + ".");
        } else {
            stock = Integer.parseInt(stockText);
        }

        if (!sku.isEmpty()) {
            if (!SKU.matcher(sku).matches()) {
                problems.add("sku: use letters, digits, dots, dashes or underscores only (up to 50). Leave it blank to have one made for you.");
            } else if (catalogue.takenSkus().contains(sku.toLowerCase(Locale.ROOT))) {
                problems.add("sku: \"" + sku + "\" is already used by another product.");
            } else if (!seenSkus.add(sku.toLowerCase(Locale.ROOT))) {
                problems.add("sku: \"" + sku + "\" appears more than once in this file.");
            }
        }
        if (!name.isEmpty() && !seenNames.add((name + "|" + variant).toLowerCase(Locale.ROOT))) {
            problems.add("name: this product (with this size, weight or colour) appears more than once in this file.");
        }

        var words = new ArrayList<String>();
        var rawWords = get.apply("search_words");
        if (!rawWords.isEmpty()) {
            for (var word : rawWords.split("[;|]")) {
                if (!word.isBlank()) {
                    words.add(word.strip());
                }
            }
            if (words.size() > 15) {
                problems.add("search_words: use at most 15 words, separated by semicolons.");
            }
            for (var word : words) {
                if (!word.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").matches("[a-z0-9][a-z0-9 -]{1,39}")) {
                    problems.add("search_words: \"" + word + "\" has characters that cannot be used (use letters, digits, spaces or hyphens; 2 to 40 characters).");
                    break;
                }
            }
        }

        NewProduct product = null;
        if (problems.isEmpty()) {
            product = new NewProduct(name, description.isEmpty() ? null : description, brand, category, sport, variant.isEmpty() ? null : variant,
                sku.isEmpty() ? null : sku, mrp, selling, stock, null, null);
        }
        return new Row(number, name, product, words, problems);
    }

    /** Text cells must not start with a spreadsheet formula character: such a value is risky when the data is exported and opened in a spreadsheet again. */
    private static void text(List<String> problems, String column, String value, boolean required, int max) {
        if (value.isEmpty()) {
            if (required) {
                problems.add(column + ": this is required.");
            }
            return;
        }
        if (value.length() > max) {
            problems.add(column + ": too long (" + value.length() + " characters; the limit is " + max + ").");
        }
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '@' || first == '\t' || first == '\r' || (first == '-' && value.length() > 1 && !Character.isWhitespace(value.charAt(1)) && !Character.isDigit(value.charAt(1)))) {
            problems.add(column + ": a value cannot start with \"" + first + "\". Remove that character.");
        }
        if (value.chars().anyMatch(c -> c < 32 && c != '\n' && c != '\r' && c != '\t')) {
            problems.add(column + ": contains characters that cannot be used.");
        }
    }

    private static UUID lookup(List<String> problems, String column, String value, Map<String, UUID> known) {
        if (value.isEmpty()) {
            problems.add(column + ": this is required.");
            return null;
        }
        var id = known.get(value.toLowerCase(Locale.ROOT));
        if (id == null) {
            problems.add(column + ": \"" + value + "\" is not in the catalogue. Use the name exactly as it appears in the product wizard" + ("brand".equals(column) ? ", or ask an administrator to add the brand." : "."));
        }
        return id;
    }

    private static BigDecimal money(List<String> problems, String column, String value) {
        if (value.isEmpty()) {
            problems.add(column + ": this is required.");
            return null;
        }
        var cleaned = value.startsWith("₹") ? value.substring(1).strip() : value;
        if (!MONEY.matcher(cleaned).matches()) {
            problems.add(column + ": \"" + value + "\" is not a price. Use digits and an optional decimal point, for example 1299 or 1299.50 (no commas or currency words).");
            return null;
        }
        var amount = new BigDecimal(cleaned);
        if (amount.compareTo(MAX_PRICE) > 0) {
            problems.add(column + ": that is higher than the system allows.");
            return null;
        }
        return amount;
    }
}
