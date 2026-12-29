package in.ac.ap.acms.evidence;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** Keeps uploaded files in a folder that is not served by the web server, under random names. A stored file is never changed or replaced. */
@Component
class EvidenceFiles {
    /** Documents that came with the demo data have other keys, and no real file behind them. */
    static final String KEY = "evidence/";

    record Stored(String key, Path path, long size, String sha256) {
    }

    private final Path folder;

    EvidenceFiles(@Value("${acms.evidence.dir}") Path folder) {
        this.folder = folder.toAbsolutePath().normalize();
    }

    Stored save(InputStream content) throws IOException {
        Files.createDirectories(folder);
        String name = UUID.randomUUID().toString();
        Path unfinished = folder.resolve(name + ".part"), path = folder.resolve(name);
        try {
            MessageDigest digest = sha256();
            long size;
            try (InputStream in = new DigestInputStream(content, digest); FileChannel file = FileChannel.open(unfinished, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                size = in.transferTo(Channels.newOutputStream(file));
                file.force(true);
            }
            Files.move(unfinished, path, StandardCopyOption.ATOMIC_MOVE);
            return new Stored(KEY + name, path, size, HexFormat.of().formatHex(digest.digest()));
        } finally {
            Files.deleteIfExists(unfinished);
        }
    }

    /** Only for an upload that was refused or could not be recorded. */
    void discard(Stored file) {
        try {
            Files.deleteIfExists(file.path());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Path path(String key) {
        if (!key.startsWith(KEY)) throw new IllegalArgumentException("Not an evidence file");
        // The rest must be the ID given by save, so a key can never point outside the folder.
        return folder.resolve(UUID.fromString(key.substring(KEY.length())).toString());
    }

    static String fingerprint(Path file) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
