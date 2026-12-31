package in.ac.ap.acms.drafting;

import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.util.List;

/** Makes the first default templates from templates/defaults.txt. Lines: "# title", "= heading", "| cell | cell" for a row of a table, "> text" on the right, and everything else is a paragraph. The layout is a demo: format to be confirmed by ACB. */
final class DefaultTemplate {
    private DefaultTemplate() {
    }

    static byte[] write(List<String> lines) {
        try (XWPFDocument file = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var page = file.getDocument().getBody().addNewSectPr();
            var size = page.addNewPgSz();
            size.setW(BigInteger.valueOf(11906));
            size.setH(BigInteger.valueOf(16838));
            XWPFHeader header = file.createHeader(HeaderFooterType.DEFAULT);
            put(header.createParagraph(), "ANTI-CORRUPTION BUREAU", true, 14, ParagraphAlignment.CENTER);
            XWPFParagraph second = header.createParagraph();
            put(second, "Government of Andhra Pradesh  ·  {{unit}}", false, 10, ParagraphAlignment.CENTER);
            second.setBorderBottom(Borders.SINGLE);
            XWPFParagraph footer = file.createFooter(HeaderFooterType.DEFAULT).createParagraph();
            put(footer, "{{document_number}}  ·  Page ", false, 9, ParagraphAlignment.CENTER);
            footer.getCTP().addNewFldSimple().setInstr("PAGE");
            XWPFTable table = null;
            for (String line : lines) {
                if (line.isBlank()) continue;
                if (line.startsWith("|")) {
                    String[] cells = line.substring(1).split("\\|");
                    XWPFTableRow row;
                    if (table == null) {
                        table = file.createTable(1, cells.length);
                        table.setWidth("100%");
                        table.setCellMargins(60, 100, 60, 100);
                        row = table.getRow(0);
                    } else row = table.createRow();
                    for (int c = 0; c < cells.length; c++) put(row.getCell(c).getParagraphs().getFirst(), cells[c].strip(), c == 0, 11, ParagraphAlignment.LEFT);
                    continue;
                }
                if (table != null) file.createParagraph().setSpacingAfter(0);
                table = null;
                XWPFParagraph p = file.createParagraph();
                boolean title = line.startsWith("# "), heading = line.startsWith("= "), right = line.startsWith("> ");
                p.setSpacingBefore(heading ? 200 : 0);
                p.setSpacingAfter(title ? 200 : heading ? 60 : 120);
                if (title || heading) p.setKeepNext(true);
                put(p, title || heading || right ? line.substring(2) : line, title || heading, title ? 16 : heading ? 12 : 11, title ? ParagraphAlignment.CENTER : right ? ParagraphAlignment.RIGHT : ParagraphAlignment.LEFT);
            }
            file.getProperties().getCoreProperties().setCreator("ACMS");
            file.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void put(XWPFParagraph p, String text, boolean bold, int size, ParagraphAlignment side) {
        p.setAlignment(side);
        XWPFRun run = p.createRun();
        run.setFontFamily("Times New Roman");
        run.setFontFamily("Noto Serif Telugu", XWPFRun.FontCharRange.cs);
        run.setFontSize(size);
        run.setBold(bold);
        run.setText(text);
    }
}
