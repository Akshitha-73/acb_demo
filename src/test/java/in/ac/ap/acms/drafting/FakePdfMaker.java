package in.ac.ap.acms.drafting;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.context.annotation.Primary;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Stands in for LibreOffice, which is not part of the test image. Writes the text of the Word file on one page. */
@Primary
public class FakePdfMaker implements PdfMaker {
    @Override
    public byte[] pdf(byte[] word) {
        try (XWPFDocument from = new XWPFDocument(new ByteArrayInputStream(word)); PDDocument to = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            to.addPage(page);
            try (PDPageContentStream text = new PDPageContentStream(to, page)) {
                text.beginText();
                text.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 6);
                text.setLeading(8);
                text.newLineAtOffset(20, 780);
                for (String line : new XWPFWordExtractor(from).getText().split("\n")) {
                    text.showText(line.replaceAll("[^ -~]", " "));
                    text.newLine();
                }
                text.endText();
            }
            to.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
