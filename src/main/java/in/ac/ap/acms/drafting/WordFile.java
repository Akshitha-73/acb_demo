package in.ac.ap.acms.drafting;

import org.apache.xmlbeans.XmlCursor;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy;
import org.apache.poi.xwpf.usermodel.*;
import org.springframework.stereotype.Component;

import javax.xml.namespace.QName;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;

/** Turns the blocks of a draft into a Word file. Every page of a document that is not approved says so, across the page and at the top. */
@Component
class WordFile {
    static final String NOT_APPROVED = "DRAFT - NOT APPROVED";
    static final String MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    /** documentNo is null until the document is approved. */
    byte[] write(List<Map<String, Object>> blocks, String documentNo) {
        try (XWPFDocument file = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            header(file, documentNo);
            for (Map<String, Object> block : blocks) add(file, block);
            // Word needs a paragraph after a table at the end.
            if (!blocks.isEmpty() && blocks.getLast().get("type").equals("table")) file.createParagraph();
            file.getProperties().getCoreProperties().setCreator("ACMS");
            file.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void header(XWPFDocument file, String documentNo) {
        if (documentNo == null) {
            var pages = new XWPFHeaderFooterPolicy(file, file.getDocument().getBody().isSetSectPr() ? file.getDocument().getBody().getSectPr() : file.getDocument().getBody().addNewSectPr());
            pages.createWatermark(NOT_APPROVED);
            // Not file.getHeaderList(): it does not know the new headers until the file is saved and opened again.
            for (XWPFHeader made : new XWPFHeader[]{pages.getDefaultHeader(), pages.getFirstPageHeader(), pages.getEvenPageHeader()}) if (made != null) paleAndDiagonal(made);
        }
        XWPFHeader header = file.createHeader(HeaderFooterType.DEFAULT);
        XWPFParagraph top = header.createParagraph();
        top.setAlignment(ParagraphAlignment.CENTER);
        XWPFRun run = run(top, documentNo == null ? NOT_APPROVED : "Anti-Corruption Bureau, Andhra Pradesh  ·  " + documentNo, documentNo == null, documentNo == null ? 11 : 9);
        if (documentNo == null) run.setColor("B42318");
        XWPFParagraph bottom = file.createFooter(HeaderFooterType.DEFAULT).createParagraph();
        bottom.setAlignment(ParagraphAlignment.CENTER);
        run(bottom, "Page ", false, 9);
        bottom.getCTP().addNewFldSimple().setInstr("PAGE");
    }

    /** The library makes the mark black and straight, which hides the text below it. */
    private static void paleAndDiagonal(XWPFHeader header) {
        try (XmlCursor at = header._getHdrFtr().newCursor()) {
            while (at.hasNextToken()) {
                if (at.toNextToken() != XmlCursor.TokenType.START || !at.getName().getLocalPart().equals("shape")) continue;
                at.setAttributeText(new QName("fillcolor"), "#dedede");
                at.setAttributeText(new QName("style"), at.getAttributeText(new QName("style")).replaceFirst("width:[^;]+;height:[^;]+;", "width:520pt;height:58pt;rotation:315;"));
            }
        }
    }

    private static void add(XWPFDocument file, Map<String, Object> block) {
        String type = (String) block.get("type");
        List<List<Map<String, Object>>> parts = Blocks.parts(block);
        switch (type) {
            case "title", "heading" -> {
                XWPFParagraph p = file.createParagraph();
                boolean title = type.equals("title");
                if (title) p.setAlignment(ParagraphAlignment.CENTER);
                p.setSpacingBefore(title ? 0 : 200);
                p.setSpacingAfter(title ? 240 : 80);
                p.setKeepNext(true);
                for (Map<String, Object> r : parts.getFirst()) run(p, (String) r.get("t"), true, title ? 16 : 13);
            }
            case "list" -> {
                for (List<Map<String, Object>> item : parts) {
                    XWPFParagraph p = file.createParagraph();
                    p.setIndentationLeft(500);
                    p.setIndentationHanging(250);
                    p.setSpacingAfter(60);
                    run(p, "•  ", false, 11);
                    runs(p, item);
                }
            }
            case "table" -> table(file, block);
            default -> {
                XWPFParagraph p = file.createParagraph();
                p.setSpacingAfter(140);
                p.setSpacingBetween(1.15);
                runs(p, parts.getFirst());
            }
        }
    }

    private static void table(XWPFDocument file, Map<String, Object> block) {
        List<?> rows = (List<?>) block.get("rows");
        int columns = rows.stream().mapToInt(r -> ((List<?>) r).size()).max().orElse(0);
        if (columns == 0) return;
        XWPFTable table = file.createTable(rows.size(), columns);
        table.setWidth("100%");
        table.setCellMargins(60, 100, 60, 100);
        List<List<Map<String, Object>>> cells = Blocks.parts(block);
        int at = 0;
        for (int r = 0; r < rows.size(); r++) {
            table.getRow(r).setCantSplitRow(true);
            for (int c = 0; c < ((List<?>) rows.get(r)).size(); c++) runs(table.getRow(r).getCell(c).getParagraphs().getFirst(), cells.get(at++));
        }
        table.getRow(0).setRepeatHeader(true);
        file.createParagraph().setSpacingAfter(60);
    }

    private static void runs(XWPFParagraph p, List<Map<String, Object>> runs) {
        for (Map<String, Object> r : runs) run(p, (String) r.get("t"), Boolean.TRUE.equals(r.get("b")), 11);
    }

    private static XWPFRun run(XWPFParagraph p, String text, boolean bold, int size) {
        XWPFRun run = p.createRun();
        run.setFontFamily("Arial");
        run.setFontFamily("Noto Sans Telugu", XWPFRun.FontCharRange.cs);
        run.setFontSize(size);
        run.setBold(bold);
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) run.addBreak();
            run.setText(lines[i], i);
        }
        return run;
    }
}
