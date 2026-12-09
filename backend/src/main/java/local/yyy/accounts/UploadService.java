package local.yyy.accounts;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
final class UploadService {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(UploadService.class);
    static final long MAX_BYTES = 10L * 1024 * 1024;
    static final int MAX_SIDE = 10_000;
    static final long MAX_PIXELS = 25_000_000L;
    private final JdbcTemplate db;
    private final ObjectStorage storage;
    private final Path tempDir;
    UploadService(JdbcTemplate db, ObjectStorage storage, @Value("${YYY_UPLOAD_TMP_DIR:.local/upload-tmp}") String tmp) {
        this.db = db; this.storage = storage; this.tempDir = Path.of(tmp).toAbsolutePath().normalize();
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    synchronized void cleanIncomplete() {
        db.query("SELECT id, object_key FROM uploads WHERE storage_state IN ('PENDING','CLEANUP_REQUIRED')",
            (rs, n) -> new Incomplete(rs.getString(1), rs.getString(2))).forEach(this::compensate);
    }

    private record Incomplete(String id, String key) {}

    private void compensate(Incomplete row) {
        try {
            // A failed JDBC response can still mean READY was committed. Never delete such an object.
            db.update("UPDATE uploads SET storage_state='CLEANUP_REQUIRED' WHERE id=? AND storage_state='PENDING'", row.id());
            var state = db.queryForList("SELECT storage_state FROM uploads WHERE id=?", String.class, row.id());
            if (!state.equals(List.of("CLEANUP_REQUIRED"))) return;
            storage.remove(row.key());
            db.update("DELETE FROM uploads WHERE id=? AND storage_state='CLEANUP_REQUIRED'", row.id());
        } catch (Exception e) {
            LOG.warn("Upload cleanup deferred: id={}, errorType={}", row.id(), e.getClass().getSimpleName());
        }
    }

    record Upload(String id, String filename, String format, long sizeBytes, int width, int height) {}
    record UploadRow(String id, String key, String filename, String format, String contentType, long sizeBytes, int width, int height) {}
    static final class InvalidImage extends RuntimeException { InvalidImage(String message) { super(message); } }
    static final class StorageFailure extends RuntimeException { StorageFailure(Throwable cause) { super(cause); } }

    synchronized Upload save(long ownerId, MultipartFile multipart) {
        if (multipart == null || multipart.isEmpty() || multipart.getSize() == 0) throw new InvalidImage("图片不能为空。");
        if (multipart.getSize() > MAX_BYTES) throw new InvalidImage("图片不能超过 10 MB。");
        Path temp = null;
        String id = UUID.randomUUID().toString();
        try {
            Files.createDirectories(tempDir);
            temp = Files.createTempFile(tempDir, "upload-", ".tmp");
            multipart.transferTo(temp);
            long size = Files.size(temp);
            if (size == 0 || size > MAX_BYTES) throw new InvalidImage("图片大小不符合要求。");
            Decoded decoded = decode(temp, multipart.getContentType());
            String format = decoded.format();
            String key = "original/" + id;
            String filename = safeFilename(multipart.getOriginalFilename());
            String contentType = contentType(format);
            String sha = sha256(temp);
            db.update("INSERT INTO uploads (id, owner_user_id, object_key, original_filename, detected_format, content_type, size_bytes, width, height, sha256, storage_state) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                id, ownerId, key, filename, format, contentType, size, decoded.width(), decoded.height(), sha, "PENDING");
            try {
                storage.put(key, temp, contentType, size);
                if (db.update("UPDATE uploads SET storage_state='READY' WHERE id=? AND owner_user_id=? AND storage_state='PENDING'", id, ownerId) != 1)
                    throw new IllegalStateException("Upload was not finalized.");
            } catch (Exception failure) {
                compensate(new Incomplete(id, key));
                throw new StorageFailure(failure);
            }
            return new Upload(id, filename, format, size, decoded.width(), decoded.height());
        } catch (InvalidImage | StorageFailure e) { throw e; }
        catch (Exception e) { throw new StorageFailure(e); }
        finally {
            if (temp != null) try { Files.deleteIfExists(temp); }
            catch (IOException e) { LOG.warn("Upload temp cleanup failed: id={}", id); }
        }
    }

    java.util.List<Upload> list(long ownerId) {
        return db.query("SELECT id, original_filename, detected_format, size_bytes, width, height FROM uploads WHERE owner_user_id=? AND storage_state='READY' ORDER BY created_at DESC",
            (rs, n) -> new Upload(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getInt(5), rs.getInt(6)), ownerId);
    }

    UploadRow findReady(long ownerId, String id) {
        return db.query("SELECT id, object_key, original_filename, detected_format, content_type, size_bytes, width, height FROM uploads WHERE id=? AND owner_user_id=? AND storage_state='READY'",
            (rs, n) -> new UploadRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6), rs.getInt(7), rs.getInt(8)), id, ownerId)
            .stream().findFirst().orElse(null);
    }

    InputStream read(UploadRow row) throws Exception { return storage.get(row.key()); }

    static Decoded decode(Path file, String declared) throws IOException {
        String format = detect(file);
        if (declared != null && !declared.isBlank() && !declared.equals("application/octet-stream") && !declared.equals(contentType(format)))
            throw new InvalidImage("图片类型与内容不一致。");
        try (InputStream input = Files.newInputStream(file)) {
            var readers = ImageIO.getImageReadersByFormatName(format);
            if (!readers.hasNext()) throw new InvalidImage("当前环境缺少图片解码器。");
            var imageReader = readers.next();
            try (var imageInput = ImageIO.createImageInputStream(input)) {
                var warning = new AtomicBoolean();
                imageReader.addIIOReadWarningListener((source, message) -> warning.set(true));
                imageReader.setInput(imageInput, true, true);
                int width = imageReader.getWidth(0), height = imageReader.getHeight(0);
                if (width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE || (long) width * height > MAX_PIXELS)
                    throw new InvalidImage("图片尺寸或内容不符合要求。");
                BufferedImage image = imageReader.read(0);
                if (image == null || warning.get() || image.getWidth() != width || image.getHeight() != height)
                    throw new InvalidImage("图片无法解码。");
                image.flush();
                return new Decoded(format, width, height);
            } finally { imageReader.dispose(); }
        } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException e) {
            throw new InvalidImage("图片无法解码。");
        }
    }

    private static String detect(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] b = in.readNBytes(16);
            if (b.length >= 3 && (b[0] & 255) == 0xff && (b[1] & 255) == 0xd8 && (b[2] & 255) == 0xff) return "JPEG";
            if (b.length >= 8 && b[0] == (byte) 0x89 && b[1] == 0x50 && b[2] == 0x4e && b[3] == 0x47 && b[4] == 0x0d && b[5] == 0x0a && b[6] == 0x1a && b[7] == 0x0a) return "PNG";
            if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "WEBP";
            throw new InvalidImage("仅支持 JPEG、PNG 或 WebP 图片。");
        }
    }

    private static String contentType(String format) { return switch (format) { case "JPEG" -> "image/jpeg"; case "PNG" -> "image/png"; case "WEBP" -> "image/webp"; default -> throw new IllegalArgumentException(); }; }
    private static String safeFilename(String raw) {
        if (raw == null) return "upload";
        String flat = raw.replace('\\', '/');
        String name = flat.substring(flat.lastIndexOf('/') + 1).replaceAll("[\\p{Cc}\\p{Cf}]", "").strip();
        if (name.isBlank()) return "upload";
        return name.substring(0, name.offsetByCodePoints(0, Math.min(255, name.codePointCount(0, name.length()))));
    }
    private static String sha256(Path file) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var in = new java.security.DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    record Decoded(String format, int width, int height) {}
}
