package in.ac.ap.acms.evidence;

import org.apache.poi.poifs.filesystem.DirectoryNode;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.zip.ZipFile;

/** The kinds of file that can be uploaded. The kind is found from the content, never from the name or from what the browser says. */
enum FileType {
    PDF("application/pdf", false, "pdf"),
    DOCX("application/vnd.openxmlformats-officedocument.wordprocessingml.document", false, "docx"),
    DOC("application/msword", false, "doc"),
    JPEG("image/jpeg", true, "jpg", "jpeg"),
    PNG("image/png", true, "png"),
    MP3("audio/mpeg", false, "mp3"),
    WAV("audio/wav", false, "wav"),
    M4A("audio/mp4", false, "m4a"),
    OGG("audio/ogg", false, "ogg", "oga", "opus"),
    MP4("video/mp4", false, "mp4", "m4v"),
    MOV("video/quicktime", false, "mov"),
    THREE_GP("video/3gpp", false, "3gp"),
    WEBM("video/webm", false, "webm");

    final String mime;
    /** Only plain images are shown in the browser. */
    final boolean preview;
    final List<String> extensions;

    FileType(String mime, boolean preview, String... extensions) {
        this.mime = mime;
        this.preview = preview;
        this.extensions = List.of(extensions);
    }

    static boolean canPreview(String mime) {
        for (FileType type : values()) if (type.mime.equals(mime)) return type.preview;
        return false;
    }

    boolean fits(String fileName) {
        return extensions.contains(fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
    }

    /** Empty for anything that is not allowed, such as a program, a web page, or a Word file with macros. */
    static Optional<FileType> of(Path file) throws IOException {
        byte[] b;
        try (InputStream in = Files.newInputStream(file)) {
            b = in.readNBytes(64);
        }
        if (starts(b, 0, "%PDF-")) return Optional.of(PDF);
        if (starts(b, 0, "PK\u0003\u0004")) return isPlainDocx(file) ? Optional.of(DOCX) : Optional.empty();
        if (bytes(b, 0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)) return isPlainDoc(file) ? Optional.of(DOC) : Optional.empty();
        if (bytes(b, 0xFF, 0xD8, 0xFF)) return Optional.of(JPEG);
        if (bytes(b, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)) return Optional.of(PNG);
        if (starts(b, 0, "RIFF") && starts(b, 8, "WAVE")) return Optional.of(WAV);
        if (starts(b, 0, "OggS")) return Optional.of(OGG);
        if (bytes(b, 0x1A, 0x45, 0xDF, 0xA3) && new String(b, StandardCharsets.ISO_8859_1).contains("webm")) return Optional.of(WEBM);
        if (starts(b, 4, "ftyp")) {
            if (starts(b, 8, "M4A") || starts(b, 8, "M4B")) return Optional.of(M4A);
            if (starts(b, 8, "qt  ")) return Optional.of(MOV);
            if (starts(b, 8, "3g")) return Optional.of(THREE_GP);
            for (String brand : List.of("mp4", "iso", "avc1", "M4V", "MSNV", "dash")) if (starts(b, 8, brand)) return Optional.of(MP4);
            return Optional.empty();
        }
        // ID3 tag, or the first frame of MPEG layer 3 sound.
        if (starts(b, 0, "ID3") || b.length > 1 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xE6) == 0xE2) return Optional.of(MP3);
        return Optional.empty();
    }

    private static boolean isPlainDocx(Path file) {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            return zip.getEntry("[Content_Types].xml") != null && zip.getEntry("word/document.xml") != null
                    && zip.stream().noneMatch(e -> e.getName().toLowerCase(Locale.ROOT).endsWith("vbaproject.bin"));
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isPlainDoc(Path file) {
        try (POIFSFileSystem office = new POIFSFileSystem(file.toFile(), true)) {
            DirectoryNode root = office.getRoot();
            return root.hasEntry("WordDocument") && !root.hasEntry("Macros") && !root.hasEntry("_VBA_PROJECT_CUR");
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static boolean starts(byte[] content, int at, String text) {
        byte[] wanted = text.getBytes(StandardCharsets.ISO_8859_1);
        if (content.length < at + wanted.length) return false;
        for (int i = 0; i < wanted.length; i++) if (content[at + i] != wanted[i]) return false;
        return true;
    }

    private static boolean bytes(byte[] content, int... wanted) {
        if (content.length < wanted.length) return false;
        for (int i = 0; i < wanted.length; i++) if ((content[i] & 0xFF) != wanted[i]) return false;
        return true;
    }
}
