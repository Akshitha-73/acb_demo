package in.ac.ap.acms.migration;

import in.ac.ap.acms.Problem;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** The first sheet of an Excel file, or a CSV file, as text. The first line has the headings. */
record TableFile(List<String> headings, List<List<String>> lines) {
    private static final HttpStatus WRONG = HttpStatus.UNPROCESSABLE_CONTENT;
    static final int MAX_BYTES = 5 * 1024 * 1024, MAX_LINES = 1000, MAX_COLUMNS = 40, MAX_TEXT = 4000;

    static TableFile read(String name, byte[] file) {
        if (file == null || file.length == 0) throw new Problem(WRONG, "import_no_file", "Choose an Excel or CSV file");
        if (file.length > MAX_BYTES) throw new Problem(WRONG, "import_too_large", "The file is larger than 5 MB");
        String ending = name == null ? "" : name.toLowerCase(Locale.ROOT);
        List<List<String>> all;
        // The content decides, not only the name.
        if (ending.endsWith(".xlsx") && file.length > 4 && file[0] == 'P' && file[1] == 'K') all = excel(file);
        else if (ending.endsWith(".csv")) all = csv(text(file));
        else throw new Problem(WRONG, "import_wrong_type", "Only .xlsx and .csv files can be read");
        all.removeIf(line -> line.stream().allMatch(String::isBlank));
        if (all.size() < 2) throw new Problem(WRONG, "import_empty", "The file needs a line with headings and at least one case");
        if (all.size() - 1 > MAX_LINES) throw new Problem(WRONG, "import_too_many", "One file can have up to 1,000 cases");
        List<String> headings = new ArrayList<>(all.removeFirst());
        while (!headings.isEmpty() && headings.getLast().isBlank()) headings.removeLast();
        if (headings.isEmpty() || headings.size() > MAX_COLUMNS) throw new Problem(WRONG, "import_columns", "The file needs 1 to 40 columns with headings");
        for (int i = 0; i < headings.size(); i++) if (headings.get(i).isBlank()) headings.set(i, "Column " + (i + 1));
        List<List<String>> lines = all.stream().map(line -> {
            List<String> full = new ArrayList<>(line.subList(0, Math.min(line.size(), headings.size())));
            while (full.size() < headings.size()) full.add("");
            return List.copyOf(full);
        }).toList();
        return new TableFile(List.copyOf(headings), lines);
    }

    private static List<List<String>> excel(byte[] file) {
        try (OPCPackage parts = OPCPackage.open(new ByteArrayInputStream(file))) {
            boolean macros = parts.getParts().stream().anyMatch(p -> p.getPartName().getName().toLowerCase(Locale.ROOT).contains("vbaproject") || p.getContentType().contains("macroEnabled"));
            if (macros) throw new Problem(WRONG, "import_macros", "Files with macros are not taken");
            try (XSSFWorkbook book = new XSSFWorkbook(parts)) {
                if (book.getNumberOfSheets() == 0) throw new Problem(WRONG, "import_empty", "The file needs a line with headings and at least one case");
                Sheet sheet = book.getSheetAt(0);
                List<List<String>> lines = new ArrayList<>();
                for (Row row : sheet) {
                    if (lines.size() > MAX_LINES + 200) throw new Problem(WRONG, "import_too_many", "One file can have up to 1,000 cases");
                    List<String> line = new ArrayList<>();
                    for (int c = 0; c < Math.min(row.getLastCellNum(), MAX_COLUMNS + 1); c++) line.add(cell(row.getCell(c)));
                    lines.add(line);
                }
                return lines;
            }
        } catch (Problem e) {
            throw e;
        } catch (Exception e) {
            throw new Problem(WRONG, "import_unreadable", "This file could not be read. Open it in Excel and save it again as .xlsx.");
        }
    }

    /** A date becomes 2026-12-31. A formula gives the value that Excel stored, and is not calculated here. */
    private static String cell(Cell cell) {
        if (cell == null) return "";
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return clean(switch (type) {
            case STRING -> cell.getStringCellValue();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case NUMERIC -> DateUtil.isCellDateFormatted(cell) ? cell.getLocalDateTimeCellValue().toLocalDate().toString() : BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
            default -> "";
        });
    }

    private static String clean(String text) {
        String value = text.replace("\u0000", "").strip();
        return value.length() > MAX_TEXT + 1 ? value.substring(0, MAX_TEXT + 1) : value;
    }

    private static String text(byte[] file) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file)).toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw new Problem(WRONG, "import_not_utf8", "Save the CSV file as \"CSV UTF-8\" in Excel, and upload it again");
        }
    }

    /** Commas, semicolons or tabs, whichever the first line has most of. A value in quotes can have any of them, and line breaks. */
    private static List<List<String>> csv(String text) {
        String first = text.lines().findFirst().orElse("");
        char between = List.of(',', ';', '\t').stream().max(Comparator.comparingLong(c -> first.chars().filter(x -> x == c).count())).orElseThrow();
        List<List<String>> lines = new ArrayList<>();
        List<String> line = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c != '"') value.append(c);
                else if (i + 1 < text.length() && text.charAt(i + 1) == '"') value.append(text.charAt(++i));
                else quoted = false;
            } else if (c == '"' && value.toString().isBlank()) {
                quoted = true;
                value.setLength(0);
            } else if (c == between || c == '\n') {
                if (line.size() <= MAX_COLUMNS) line.add(clean(value.toString()));
                value.setLength(0);
                if (c == '\n') {
                    lines.add(line);
                    line = new ArrayList<>();
                    if (lines.size() > MAX_LINES + 200) throw new Problem(WRONG, "import_too_many", "One file can have up to 1,000 cases");
                }
            } else if (c != '\r') value.append(c);
        }
        if (quoted) throw new Problem(WRONG, "import_unreadable", "A quotation mark in the file is not closed");
        line.add(clean(value.toString()));
        lines.add(line);
        return lines;
    }

    /** A file to try it with. Everything in it is fictional, and some lines have mistakes on purpose. */
    static byte[] sample(List<List<String>> rows) {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = book.createSheet("Old cases (fictional)");
            CellStyle head = book.createCellStyle();
            Font bold = book.createFont();
            bold.setBold(true);
            head.setFont(bold);
            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r);
                for (int c = 0; c < rows.get(r).size(); c++) {
                    Cell cell = row.createCell(c);
                    cell.setCellValue(rows.get(r).get(c));
                    if (r == 0) cell.setCellStyle(head);
                }
            }
            for (int c = 0; c < rows.getFirst().size(); c++) sheet.setColumnWidth(c, 22 * 256);
            sheet.createFreezePane(0, 1);
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
