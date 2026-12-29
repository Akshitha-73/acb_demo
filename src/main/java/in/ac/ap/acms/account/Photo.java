package in.ac.ap.acms.account;

import in.ac.ap.acms.registration.InvalidForm;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** Reads an uploaded JPG or PNG and draws it again as a small square JPEG. That also drops the place and camera details that phones put in photos. */
final class Photo {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final long MAX_PIXELS = 40_000_000;
    private static final int SIDE = 256;

    private Photo() {
    }

    static byte[] read(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) throw InvalidForm.wrong(Map.of("file", "required"));
        if (file.getSize() > MAX_BYTES) throw InvalidForm.wrong(Map.of("file", "photo_too_large"));
        BufferedImage picture = decode(file.getBytes());
        if (picture == null) throw InvalidForm.wrong(Map.of("file", "not_a_photo"));
        int side = Math.min(picture.getWidth(), picture.getHeight()), left = (picture.getWidth() - side) / 2, top = (picture.getHeight() - side) / 2;
        BufferedImage small = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_RGB);
        Graphics2D pen = small.createGraphics();
        pen.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        pen.setColor(Color.WHITE);
        pen.fillRect(0, 0, SIDE, SIDE);
        pen.drawImage(picture, 0, 0, SIDE, SIDE, left, top, left + side, top + side, null);
        pen.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(small, "jpg", out);
        return out.toByteArray();
    }

    /** The content decides, never the file name. The size is read before the picture is unpacked, because a tiny file can unpack to gigabytes. */
    private static BufferedImage decode(byte[] bytes) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                if (!Set.of("jpeg", "png").contains(reader.getFormatName().toLowerCase())) return null;
                reader.setInput(in, true, true);
                return (long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS ? null : reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return null; // damaged
        }
    }
}
