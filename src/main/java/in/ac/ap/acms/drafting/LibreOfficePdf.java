package in.ac.ap.acms.drafting;

import in.ac.ap.acms.Problem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Runs LibreOffice, which is part of the app's image, for one file at a time. It has its own empty folder and profile, and is stopped after a minute. */
@Component
class LibreOfficePdf implements PdfMaker {
    private static final Logger log = LoggerFactory.getLogger(LibreOfficePdf.class);
    private final Semaphore one = new Semaphore(1, true);
    private final String program;

    LibreOfficePdf(@Value("${acms.pdf.program}") String program) {
        this.program = program;
    }

    @Override
    public byte[] pdf(byte[] word) {
        Path folder = null;
        boolean mine = false;
        try {
            mine = one.tryAcquire(60, TimeUnit.SECONDS);
            if (!mine) throw new IOException("busy");
            folder = Files.createTempDirectory("acms-pdf");
            Files.write(folder.resolve("document.docx"), word);
            ProcessBuilder start = new ProcessBuilder(program, "--headless", "--norestore", "--nolockcheck", "-env:UserInstallation=" + folder.resolve("profile").toUri(), "--convert-to", "pdf", "--outdir", folder.toString(), folder.resolve("document.docx").toString())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            // Without the app's environment, which holds the database password.
            String path = System.getenv("PATH");
            start.environment().clear();
            if (path != null) start.environment().put("PATH", path);
            start.environment().put("HOME", folder.toString());
            Process process = start.start();
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                throw new IOException("too slow");
            }
            return Files.readAllBytes(folder.resolve("document.pdf"));
        } catch (IOException e) {
            log.warn("No PDF was made: {}", e.toString());
            throw new Problem(HttpStatus.SERVICE_UNAVAILABLE, "pdf_unavailable", "The PDF could not be made. Try again, or download the Word file.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Problem(HttpStatus.SERVICE_UNAVAILABLE, "pdf_unavailable", "The PDF could not be made. Try again, or download the Word file.");
        } finally {
            if (mine) one.release();
            if (folder != null) try {
                FileSystemUtils.deleteRecursively(folder);
            } catch (IOException e) {
                log.warn("A temporary folder could not be removed: {}", folder);
            }
        }
    }
}
