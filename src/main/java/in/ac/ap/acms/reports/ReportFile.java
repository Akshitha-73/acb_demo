package in.ac.ap.acms.reports;

import in.ac.ap.acms.reports.ReportService.Head;
import in.ac.ap.acms.reports.ReportService.Line;
import in.ac.ap.acms.reports.ReportService.Report;
import in.ac.ap.acms.reports.ReportService.Section;
import in.ac.ap.acms.reports.ReportSpec.Column;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STPageOrientation;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.util.*;

/** Writes a report as an Excel file, or as a Word file that becomes the PDF. In English, like the other files with figures. */
final class ReportFile {
    private ReportFile() {
    }

    private static final String USE = "For official use. It counts only the cases that this person may open.";

    /** What stands above the numbers. */
    static List<String> top(Report r, List<String> filters, String person) {
        List<String> lines = new ArrayList<>(List.of("Period: " + (r.from() == null ? "all time" : r.from() + " to " + r.to()) + ". Pending and overdue: as of " + r.today()));
        if (!filters.isEmpty()) lines.add(String.join(". ", filters));
        lines.add("Made on " + r.today() + " for " + person + ". " + USE);
        if (r.cases() != null && r.count() > r.cases().size()) lines.add("The first " + r.cases().size() + " of " + r.count() + " cases are listed.");
        return lines;
    }

    // ---------- Excel ----------

    static byte[] excel(Report r, String name, List<String> top) {
        try (SXSSFWorkbook book = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle title = book.createCellStyle(), head = book.createCellStyle();
            Font big = book.createFont(), bold = book.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 15);
            title.setFont(big);
            bold.setBold(true);
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setWrapText(true);
            head.setVerticalAlignment(VerticalAlignment.TOP);
            Sheet sheet = book.createSheet("Report");
            sheet.setColumnWidth(0, 42 * 256);
            for (int c = 1; c < 5; c++) sheet.setColumnWidth(c, 16 * 256);
            int at = 0;
            Cell first = sheet.createRow(at++).createCell(0);
            first.setCellValue(name);
            first.setCellStyle(title);
            for (String line : top) sheet.createRow(at++).createCell(0).setCellValue(line);
            for (Section s : r.sections()) {
                at++;
                Row heads = sheet.createRow(at++);
                cell(heads, 0, ReportService.title(s.group()), head);
                for (int c = 0; c < s.heads().size(); c++) cell(heads, c + 1, ReportService.title(s.heads().get(c)), head);
                for (Line line : s.rows()) {
                    Row row = sheet.createRow(at++);
                    cell(row, 0, line.name() == null ? "Total" : line.name(), null);
                    for (int c = 0; c < line.cells().size(); c++) cell(row, c + 1, line.cells().get(c), null);
                }
                if (s.rows().isEmpty()) sheet.createRow(at++).createCell(0).setCellValue("No cases");
            }
            if (r.cases() != null) {
                Sheet list = book.createSheet("Cases");
                Row heads = list.createRow(0);
                cell(heads, 0, "Case number", head);
                list.setColumnWidth(0, 20 * 256);
                List<Column> columns = r.spec().columns();
                for (int c = 0; c < columns.size(); c++) {
                    cell(heads, c + 1, columns.get(c).title, head);
                    list.setColumnWidth(c + 1, 24 * 256);
                }
                int n = 1;
                for (Map<String, Object> one : r.cases()) {
                    Row row = list.createRow(n++);
                    cell(row, 0, one.get("id"), null);
                    for (int c = 0; c < columns.size(); c++) cell(row, c + 1, one.get(columns.get(c).key), null);
                }
                list.createFreezePane(1, 1);
                list.setAutoFilter(new CellRangeAddress(0, Math.max(1, n - 1), 0, columns.size()));
            }
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Words are written as words, so Excel never runs one as a formula. */
    private static void cell(Row row, int at, Object value, CellStyle style) {
        Cell cell = row.createCell(at);
        if (value instanceof Number n) cell.setCellValue(n.doubleValue());
        else if (value != null) cell.setCellValue(value.toString());
        if (style != null) cell.setCellStyle(style);
    }

    // ---------- Word, for the PDF ----------

    static byte[] word(Report r, String name, List<String> top) {
        try (XWPFDocument file = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CTSectPr page = file.getDocument().getBody().addNewSectPr();
            if (r.cases() != null) {
                CTPageSz size = page.addNewPgSz();
                size.setOrient(STPageOrientation.LANDSCAPE);
                size.setW(BigInteger.valueOf(16838));
                size.setH(BigInteger.valueOf(11906));
            } else {
                CTPageSz size = page.addNewPgSz();
                size.setW(BigInteger.valueOf(11906));
                size.setH(BigInteger.valueOf(16838));
            }
            XWPFParagraph above = file.createHeader(HeaderFooterType.DEFAULT).createParagraph();
            write(above, "Anti-Corruption Bureau, Andhra Pradesh", false, 9);
            XWPFParagraph below = file.createFooter(HeaderFooterType.DEFAULT).createParagraph();
            write(below, "For official use  ·  Page ", false, 9);
            below.getCTP().addNewFldSimple().setInstr("PAGE");
            write(file.createParagraph(), name, true, 16);
            for (String line : top) write(file.createParagraph(), line, false, 10);
            for (Section s : r.sections()) {
                List<List<Object>> rows = new ArrayList<>();
                List<Object> heads = new ArrayList<>(List.of(ReportService.title(s.group())));
                for (Head h : s.heads()) heads.add(ReportService.title(h));
                rows.add(heads);
                for (Line line : s.rows()) {
                    List<Object> row = new ArrayList<>(List.of(line.name() == null ? "Total" : line.name()));
                    row.addAll(line.cells());
                    rows.add(row);
                }
                table(file, "By " + ReportService.title(s.group()).toLowerCase(Locale.ROOT), rows);
            }
            if (r.cases() != null) {
                List<List<Object>> rows = new ArrayList<>();
                List<Object> heads = new ArrayList<>(List.of("Case number"));
                r.spec().columns().forEach(c -> heads.add(c.title));
                rows.add(heads);
                for (Map<String, Object> one : r.cases()) {
                    List<Object> row = new ArrayList<>(List.of(one.get("id")));
                    r.spec().columns().forEach(c -> row.add(one.get(c.key)));
                    rows.add(row);
                }
                table(file, "Cases", rows);
            }
            file.createParagraph();
            file.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void table(XWPFDocument file, String title, List<List<Object>> rows) {
        XWPFParagraph above = file.createParagraph();
        above.setSpacingBefore(240);
        above.setKeepNext(true);
        write(above, title.equals("By all cases") ? "All cases" : title, true, 12);
        if (rows.size() == 1) {
            write(file.createParagraph(), "No cases", false, 10);
            return;
        }
        XWPFTable table = file.createTable();
        table.setWidth("100%");
        table.setCellMargins(40, 80, 40, 80);
        for (int r = 0; r < rows.size(); r++) {
            XWPFTableRow row = r == 0 ? table.getRow(0) : table.createRow();
            row.setCantSplitRow(true);
            for (int c = 0; c < rows.get(r).size(); c++) {
                XWPFTableCell cell = c < row.getTableCells().size() ? row.getCell(c) : row.createCell();
                Object value = rows.get(r).get(c);
                if (r == 0) cell.setColor("E7ECF3");
                if (value instanceof Number) cell.getParagraphs().getFirst().setAlignment(ParagraphAlignment.RIGHT);
                write(cell.getParagraphs().getFirst(), Objects.toString(value, ""), r == 0, 9);
            }
        }
        table.getRow(0).setRepeatHeader(true);
    }

    private static void write(XWPFParagraph p, String text, boolean bold, int size) {
        XWPFRun run = p.createRun();
        run.setFontFamily("Arial");
        run.setFontFamily("Noto Sans Telugu", XWPFRun.FontCharRange.cs);
        run.setFontSize(size);
        run.setBold(bold);
        run.setText(text);
        p.setSpacingAfter(40);
    }
}
