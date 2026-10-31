package wcwdfu.weasel.chat.storage;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.chat.service.ChatApiException;

/** Shared upload validation; validation never writes an attachment or changes its bytes. */
public final class ImageUploadValidator {
    private ImageUploadValidator() { }

    public static Image validate(MultipartFile file, long maxBytes, long maxPixels) {
        if (file == null || file.isEmpty()) throw invalid("Image file is required.", Map.of("parameter", "image"));
        if (file.getSize() > maxBytes) throw invalid("Image file is too large.", Map.of("maxImageBytes", maxBytes));
        String mime = file.getContentType() == null ? "" : file.getContentType().trim().toLowerCase(Locale.ROOT);
        if (!"image/png".equals(mime) && !"image/jpeg".equals(mime)) {
            throw invalid("Only PNG and JPEG image attachments are supported.", Map.of("mimeType", mime));
        }
        try (InputStream stream = file.getInputStream()) {
            byte[] bytes = stream.readNBytes(Math.toIntExact(maxBytes + 1));
            if (bytes.length > maxBytes) throw invalid("Image file is too large.", Map.of("maxImageBytes", maxBytes));
            return new Image(bytes, mime, decode(bytes, mime, maxPixels));
        } catch (ChatApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw invalid("Image file could not be decoded.", Map.of("mimeType", mime));
        }
    }

    private static BufferedImage decode(byte[] bytes, String mime, long maxPixels) throws Exception {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalid("Image file could not be decoded.", Map.of("mimeType", mime));
            ImageReader reader = readers.next();
            try {
                String decodedMime = switch (reader.getFormatName().toLowerCase(Locale.ROOT)) {
                    case "jpeg", "jpg" -> "image/jpeg";
                    case "png" -> "image/png";
                    default -> "";
                };
                if (!mime.equals(decodedMime)) throw invalid("Image format does not match its MIME type.", Map.of("mimeType", mime));
                if ("image/png".equals(mime) && pngChunkOffset(bytes, "acTL") >= 0) {
                    throw invalid("Animated image attachments are not supported.", Map.of("mimeType", mime));
                }
                reader.setInput(input);
                long pixels = Math.multiplyExact((long) reader.getWidth(0), (long) reader.getHeight(0));
                if (pixels > maxPixels) {
                    throw invalid("Image dimensions are too large.", Map.of("maxPixelCount", maxPixels, "pixelCount", pixels));
                }
                BufferedImage image = reader.read(0);
                if (image == null) throw invalid("Image file could not be decoded.", Map.of("mimeType", mime));
                return image;
            } finally {
                reader.dispose();
            }
        }
    }

    static int pngChunkOffset(byte[] bytes, String type) {
        int offset = 8;
        while (offset + 12L <= bytes.length) {
            long length = Integer.toUnsignedLong(ByteBuffer.wrap(bytes, offset, 4).getInt());
            if (offset + 12L + length > bytes.length) return -1;
            if (bytes[offset + 4] == type.charAt(0) && bytes[offset + 5] == type.charAt(1)
                && bytes[offset + 6] == type.charAt(2) && bytes[offset + 7] == type.charAt(3)) return offset;
            offset += (int) (12L + length);
        }
        return -1;
    }

    private static ChatApiException invalid(String message, Map<String, Object> details) {
        return new ChatApiException(HttpStatus.BAD_REQUEST, "CHAT_INVALID_REQUEST", message, details);
    }

    public record Image(byte[] bytes, String mimeType, BufferedImage decoded) { }
}
