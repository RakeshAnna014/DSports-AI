package com.dsports.productadmin;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A small, strict CSV reader (RFC 4180): comma separated, double-quote quoting with "" for a quote, quoted cells may contain commas and line breaks,
 * CRLF or LF line ends, an optional UTF-8 byte-order mark (spreadsheets add one). It refuses bytes that are not valid UTF-8 and files with NUL bytes,
 * so a binary file or the wrong encoding is reported instead of being half-read. Blank lines are skipped.
 */
final class CsvReader {

    static final class CsvException extends Exception {
        CsvException(String message) {
            super(message);
        }
    }

    private CsvReader() {
    }

    static List<List<String>> read(byte[] bytes) throws CsvException {
        for (byte b : bytes) {
            if (b == 0) {
                throw new CsvException("This does not look like a CSV text file.");
            }
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new CsvException("The file is not saved as UTF-8. In your spreadsheet choose Save As > CSV UTF-8.");
        }
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        var rows = new ArrayList<List<String>>();
        var row = new ArrayList<String>();
        var cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(c);
                }
                continue;
            }
            switch (c) {
                case '"' -> {
                    if (!cell.toString().isBlank()) {
                        throw new CsvException("A quotation mark appears in the middle of a value. Put the whole value in quotes.");
                    }
                    cell.setLength(0);
                    quoted = true;
                }
                case ',' -> {
                    row.add(cell.toString());
                    cell.setLength(0);
                }
                case '\r' -> {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                    endRow(rows, row, cell);
                }
                case '\n' -> {
                    endRow(rows, row, cell);
                }
                default -> {
                    cell.append(c);
                }
            }
        }
        if (quoted) {
            throw new CsvException("A quotation mark was opened but never closed.");
        }
        endRow(rows, row, cell);
        return rows;
    }

    private static void endRow(List<List<String>> rows, ArrayList<String> row, StringBuilder cell) {
        if (row.isEmpty() && cell.toString().isBlank()) {
            cell.setLength(0);
            return;                                                   // a blank line
        }
        row.add(cell.toString());
        cell.setLength(0);
        rows.add(new ArrayList<>(row));
        row.clear();
    }
}
