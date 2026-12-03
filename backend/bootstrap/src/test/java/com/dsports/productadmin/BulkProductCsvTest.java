package com.dsports.productadmin;

import com.dsports.productadmin.BulkProductCsv.Catalogue;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BulkProductCsvTest {

    private static final UUID BRAND = UUID.randomUUID();
    private static final UUID SPORT = UUID.randomUUID();
    private static final UUID CATEGORY = UUID.randomUUID();
    private static final Catalogue CATALOGUE = new Catalogue(Map.of("sg", BRAND), Map.of("cricket", SPORT), Map.of("bat", CATEGORY), Set.of("taken-1"));
    private static final String HEADER = "name,description,sport,category,brand,selling_price,mrp,starting_stock,variant_label,sku,search_words\r\n";

    private static BulkProductCsv.Result check(String csv) {
        return BulkProductCsv.check(csv.getBytes(StandardCharsets.UTF_8), CATALOGUE);
    }

    private static String row(String... overrides) {
        var values = new java.util.LinkedHashMap<String, String>();
        values.put("name", "Willow Bat");
        values.put("description", "Light and balanced");
        values.put("sport", "Cricket");
        values.put("category", "Bat");
        values.put("brand", "SG");
        values.put("selling_price", "4499");
        values.put("mrp", "4999");
        values.put("starting_stock", "10");
        values.put("variant_label", "Size 5");
        values.put("sku", "");
        values.put("search_words", "club; adult");
        for (int i = 0; i < overrides.length; i += 2) {
            values.put(overrides[i], overrides[i + 1]);
        }
        return String.join(",", values.values().stream().map(v -> v.contains(",") || v.contains("\"") ? "\"" + v.replace("\"", "\"\"") + "\"" : v).toList()) + "\r\n";
    }

    private static List<String> problems(String csv) {
        return check(csv).rows().stream().flatMap(r -> r.problems().stream()).toList();
    }

    @Test
    void theTemplateIsAValidFileThatMatchesTheCatalogueColumns() {
        var template = BulkProductCsv.template();
        assertThat(template).startsWith(String.join(",", BulkProductCsv.COLUMNS));
        var result = check(template);
        assertThat(result.fileProblems()).isEmpty();
        assertThat(result.rows()).hasSize(1);
        assertThat(result.rows().get(0).problems()).hasSize(0);   // example brand, sport and category exist in the test catalogue
    }

    @Test
    void aGoodRowBecomesADraftWithEverythingResolved() {
        var result = check(HEADER + row());
        assertThat(result.ok()).isTrue();
        var product = result.rows().get(0).product();
        assertThat(product.name()).isEqualTo("Willow Bat");
        assertThat(product.brandId()).isEqualTo(BRAND);
        assertThat(product.sportId()).isEqualTo(SPORT);
        assertThat(product.categoryId()).isEqualTo(CATEGORY);
        assertThat(product.sellingPrice()).isEqualByComparingTo("4499");
        assertThat(product.mrp()).isEqualByComparingTo("4999");
        assertThat(product.startingStock()).isEqualTo(10);
        assertThat(product.variantLabel()).isEqualTo("Size 5");
        assertThat(product.sku()).isNull();                       // made for the product
        assertThat(result.rows().get(0).searchWords()).containsExactly("club", "adult");
        assertThat(result.rows().get(0).number()).isEqualTo(2);   // the header is row 1
    }

    @Test
    void namesAreMatchedWithoutCareForCaseOrSpaces_andCommasInsideQuotesAreKept() {
        var result = check(HEADER + row("brand", "  sg ", "sport", "CRICKET", "description", "Light, balanced, \"pro\" grade"));
        assertThat(result.ok()).isTrue();
        assertThat(result.rows().get(0).product().description()).isEqualTo("Light, balanced, \"pro\" grade");
    }

    @Test
    void everyProblemNamesTheColumnAndSaysWhatToDo() {
        var all = problems(HEADER + row("name", "", "sport", "Curling", "brand", "Nobody", "category", "Hat", "selling_price", "abc", "mrp", "", "starting_stock", "-4"));
        assertThat(all).anyMatch(p -> p.startsWith("name: this is required"));
        assertThat(all).anyMatch(p -> p.startsWith("sport: \"Curling\" is not in the catalogue"));
        assertThat(all).anyMatch(p -> p.startsWith("brand: \"Nobody\" is not in the catalogue") && p.contains("ask an administrator"));
        assertThat(all).anyMatch(p -> p.startsWith("category: \"Hat\""));
        assertThat(all).anyMatch(p -> p.startsWith("selling_price: \"abc\" is not a price"));
        assertThat(all).anyMatch(p -> p.startsWith("mrp: this is required"));
        assertThat(all).anyMatch(p -> p.startsWith("starting_stock: use a whole number"));
    }

    @Test
    void moneyRules() {
        assertThat(problems(HEADER + row("selling_price", "5000", "mrp", "4999"))).containsExactly("mrp: the MRP cannot be lower than the selling price.");
        assertThat(problems(HEADER + row("selling_price", "0", "mrp", "10"))).containsExactly("selling_price: the price must be more than zero.");
        assertThat(problems(HEADER + row("selling_price", "1,299", "mrp", "1500"))).hasSize(1).first().asString().contains("no commas");
        assertThat(problems(HEADER + row("selling_price", "99999999", "mrp", "99999999"))).isNotEmpty();
        assertThat(check(HEADER + row("selling_price", "₹1299.50", "mrp", "1500")).ok()).isTrue();
        assertThat(problems(HEADER + row("starting_stock", "100001"))).hasSize(1);
        assertThat(check(HEADER + row("starting_stock", "0")).ok()).isTrue();
    }

    @Test
    void skuRules() {
        assertThat(problems(HEADER + row("sku", "TAKEN-1"))).containsExactly("sku: \"TAKEN-1\" is already used by another product.");
        assertThat(problems(HEADER + row("sku", "A B"))).hasSize(1);
        assertThat(problems(HEADER + row("sku", "NEW-1", "name", "One") + row("sku", "new-1", "name", "Two"))).containsExactly("sku: \"new-1\" appears more than once in this file.");
        assertThat(check(HEADER + row("sku", "NEW-2")).ok()).isTrue();
    }

    @Test
    void theSameProductTwiceInOneFileIsReported() {
        assertThat(problems(HEADER + row() + row())).containsExactly("name: this product (with this size, weight or colour) appears more than once in this file.");
        assertThat(check(HEADER + row() + row("variant_label", "Size 6")).ok()).isTrue();
    }

    @Test
    void searchWordsAreCheckedLikeInTheWizard() {
        assertThat(problems(HEADER + row("search_words", "<script>"))).hasSize(1);
        assertThat(problems(HEADER + row("search_words", String.join(";", java.util.Collections.nCopies(16, "word"))))).anyMatch(p -> p.contains("at most 15"));
    }

    @Test
    void textThatStartsLikeAFormulaIsRefused() {
        for (var bad : List.of("=HYPERLINK(\"http://x\")", "+1+1", "@SUM(A1)", "-cmd")) {
            assertThat(problems(HEADER + row("name", bad))).as(bad).anyMatch(p -> p.startsWith("name: a value cannot start with"));
        }
        assertThat(check(HEADER + row("name", "-5 degree gloves")).ok()).isTrue();     // a minus before a digit is just text
    }

    @Test
    void lengthsAreChecked() {
        assertThat(problems(HEADER + row("name", "x".repeat(201)))).anyMatch(p -> p.startsWith("name: too long"));
        assertThat(problems(HEADER + row("description", "x".repeat(2001)))).anyMatch(p -> p.startsWith("description: too long"));
        assertThat(problems(HEADER + row("variant_label", "x".repeat(41)))).anyMatch(p -> p.startsWith("variant_label: too long"));
    }

    @Test
    void headerProblemsAreReportedForTheFileAndNothingIsCheckedRowByRow() {
        var noPrice = check("name,sport,category,brand,mrp,starting_stock\r\nBat,Cricket,Bat,SG,10,1\r\n");
        assertThat(noPrice.fileProblems()).anyMatch(p -> p.contains("\"selling_price\""));
        assertThat(noPrice.rows()).isEmpty();
        assertThat(check(HEADER).fileProblems()).anyMatch(p -> p.contains("no products below"));
        assertThat(check("name,name\r\nx,y\r\n").fileProblems()).anyMatch(p -> p.contains("appears twice"));
    }

    @Test
    void anUnknownColumnIsIgnoredAndColumnOrderDoesNotMatter() {
        var csv = "starting_stock,mrp,selling_price,brand,category,sport,Name,notes\r\n5,200,150,SG,Bat,Cricket,Grip,ignore me\r\n";
        var result = check(csv);
        assertThat(result.ok()).isTrue();
        assertThat(result.rows().get(0).product().name()).isEqualTo("Grip");
    }

    @Test
    void aRowWithMoreValuesThanTheHeaderIsReported() {
        assertThat(problems(HEADER + row().trim() + ",extra,more\r\n")).anyMatch(p -> p.contains("more values than the header"));
    }

    @Test
    void sizeLimits() {
        assertThat(BulkProductCsv.check(new byte[0], CATALOGUE).fileProblems()).containsExactly("The file is empty.");
        assertThat(BulkProductCsv.check(new byte[BulkProductCsv.MAX_BYTES + 1], CATALOGUE).fileProblems()).anyMatch(p -> p.contains("larger than 1 MB"));
        var many = new StringBuilder(HEADER);
        for (int i = 0; i <= BulkProductCsv.MAX_ROWS; i++) {
            many.append(row("name", "Product " + i));
        }
        assertThat(check(many.toString()).fileProblems()).anyMatch(p -> p.contains("at most 200"));
        var exactly = new StringBuilder(HEADER);
        for (int i = 0; i < BulkProductCsv.MAX_ROWS; i++) {
            exactly.append(row("name", "Product " + i));
        }
        assertThat(check(exactly.toString()).ok()).isTrue();
    }

    @Test
    void notATextFileIsExplained() {
        assertThat(BulkProductCsv.check(new byte[]{'P', 'K', 3, 4, 0, 0, 1}, CATALOGUE).fileProblems()).containsExactly("This does not look like a CSV text file.");
        assertThat(BulkProductCsv.check(new byte[]{'n', 'a', 'm', 'e', '\n', (byte) 0xE9}, CATALOGUE).fileProblems()).anyMatch(p -> p.contains("UTF-8"));
    }

    @Test
    void readerHandlesBomQuotesLineBreaksAndBlankLines() throws Exception {
        var text = "﻿a,b,c\r\n\r\n\"x, y\",\"he said \"\"hi\"\"\",\"line1\nline2\"\n1,,\n";
        var rows = CsvReader.read(text.getBytes(StandardCharsets.UTF_8));
        assertThat(rows).containsExactly(List.of("a", "b", "c"), List.of("x, y", "he said \"hi\"", "line1\nline2"), List.of("1", "", ""));
        assertThatThrownBy(() -> CsvReader.read("a,\"open".getBytes(StandardCharsets.UTF_8))).hasMessageContaining("never closed");
        assertThatThrownBy(() -> CsvReader.read("a,b\"c\n".getBytes(StandardCharsets.UTF_8))).hasMessageContaining("middle of a value");
    }
}
