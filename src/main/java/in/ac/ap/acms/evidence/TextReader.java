package in.ac.ap.acms.evidence;

import jakarta.annotation.PreDestroy;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads the text of PDF and Word files for the AI search. The text is only stored and searched, never followed. A damaged or hostile file must not stop the app. */
@Component
class TextReader {
    private static final Logger log = LoggerFactory.getLogger(TextReader.class);
    private static final int MAX_TEXT = 500_000, MAX_WAIT_SECONDS = 60;
    private static final long MAX_UNPACKED = 100_000_000, MAX_OLD_WORD = 30_000_000;

    /** Page is empty for Word files, which have no fixed pages. */
    record Page(Integer number, String text) {
    }

    /** Status is complete, partial (only the first part was read), no_text (such as a scan), failed, or none for other kinds of file. */
    record Text(String status, List<Page> pages) {
    }

    private final ExecutorService workers = Executors.newFixedThreadPool(2, r -> {
        Thread thread = new Thread(r, "evidence-text");
        thread.setDaemon(true);
        return thread;
    });

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }

    Text read(Path file, FileType type) {
        if (type != FileType.PDF && type != FileType.DOCX && type != FileType.DOC) return new Text("none", List.of());
        Future<Text> reading = workers.submit(() -> {
            Collector all = new Collector();
            switch (type) {
                case PDF -> readPdf(file, all);
                case DOCX -> readDocx(file, all);
                default -> readDoc(file, all);
            }
            return all.result();
        });
        try {
            return reading.get(MAX_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            reading.cancel(true);
            log.warn("Could not read the text of an uploaded {} file: {}", type, e.getCause() == null ? "too slow" : e.getCause().getClass().getSimpleName());
        } catch (InterruptedException e) {
            reading.cancel(true);
            Thread.currentThread().interrupt();
        }
        return new Text("failed", List.of());
    }

    private static class Collector {
        final List<Page> pages = new ArrayList<>();
        int length;
        boolean cut;

        void add(Integer page, String text) {
            // PostgreSQL cannot store a zero character.
            String clean = text.replace("\u0000", "").strip();
            if (clean.length() > MAX_TEXT - length) {
                clean = clean.substring(0, MAX_TEXT - length);
                cut = true;
            }
            length += clean.length();
            if (!clean.isEmpty()) pages.add(new Page(page, clean));
        }

        Text result() {
            return new Text(pages.isEmpty() ? "no_text" : cut ? "partial" : "complete", pages);
        }
    }

    private static void readPdf(Path file, Collector all) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(file.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= pdf.getNumberOfPages() && !all.cut && !Thread.currentThread().isInterrupted(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                all.add(page, stripper.getText(pdf));
            }
        }
    }

    /** A Word file is a zip of XML files. Reading it as a stream keeps a huge or crafted file out of memory. */
    private static void readDocx(Path file, Collector all) throws Exception {
        XMLInputFactory xml = XMLInputFactory.newFactory();
        xml.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        xml.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (ZipFile zip = new ZipFile(file.toFile())) {
            for (String part : List.of("word/document.xml", "word/footnotes.xml", "word/endnotes.xml", "word/comments.xml")) {
                ZipEntry entry = zip.getEntry(part);
                if (entry == null || all.cut) continue;
                StringBuilder text = new StringBuilder();
                try (InputStream in = new Limited(zip.getInputStream(entry))) {
                    XMLStreamReader reader = xml.createXMLStreamReader(in);
                    boolean inText = false;
                    while (reader.hasNext() && text.length() <= MAX_TEXT) {
                        int event = reader.next();
                        if (event == XMLStreamConstants.START_ELEMENT) {
                            String name = reader.getLocalName();
                            inText = name.equals("t");
                            if (name.equals("tab")) text.append(' ');
                            if (name.equals("br")) text.append('\n');
                        } else if (event == XMLStreamConstants.END_ELEMENT) {
                            inText = false;
                            if (reader.getLocalName().equals("p")) text.append('\n');
                        } else if (inText && reader.hasText()) text.append(reader.getText());
                    }
                }
                all.add(null, text.toString());
            }
        }
    }

    private static void readDoc(Path file, Collector all) throws IOException {
        if (Files.size(file) > MAX_OLD_WORD) throw new IOException("Too large to read");
        try (POIFSFileSystem office = new POIFSFileSystem(file.toFile(), true); WordExtractor word = new WordExtractor(office)) {
            all.add(null, WordExtractor.stripFields(word.getText()));
        }
    }

    /** Stops a small zip that unpacks to an enormous file. */
    private static class Limited extends FilterInputStream {
        private long left = MAX_UNPACKED;

        Limited(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) count(1);
            return value;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) count(n);
            return n;
        }

        private void count(int n) throws IOException {
            if ((left -= n) < 0) throw new IOException("Unpacks to too much");
        }
    }
}
