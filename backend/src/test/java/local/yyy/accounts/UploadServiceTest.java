package local.yyy.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class UploadServiceTest {
    private static final byte[] PNG_1X1 = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");

    @Test
    void decodesPngAndRejectsDeclaredMimeMismatch() throws Exception {
        Path file = Files.createTempFile("t002-png-", ".png");
        try {
            Files.write(file, PNG_1X1);
            var decoded = UploadService.decode(file, "image/png");
            assertThat(decoded.format()).isEqualTo("PNG");
            assertThat(decoded.width()).isEqualTo(1);
            assertThat(decoded.height()).isEqualTo(1);
            assertThatThrownBy(() -> UploadService.decode(file, "image/jpeg"))
                .isInstanceOf(UploadService.InvalidImage.class);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void rejectsEmptyFakeAndCorruptBytes() throws Exception {
        Path empty = Files.createTempFile("t002-empty-", ".bin");
        Path fake = Files.createTempFile("t002-fake-", ".bin");
        Path corrupt = Files.createTempFile("t002-corrupt-", ".jpg");
        try {
            Files.write(fake, "not an image".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            Files.write(corrupt, new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xd9});
            assertThatThrownBy(() -> UploadService.decode(empty, "image/png"))
                .isInstanceOf(UploadService.InvalidImage.class);
            assertThatThrownBy(() -> UploadService.decode(fake, "image/png"))
                .isInstanceOf(UploadService.InvalidImage.class);
            assertThatThrownBy(() -> UploadService.decode(corrupt, "image/jpeg"))
                .isInstanceOf(UploadService.InvalidImage.class);
        } finally {
            Files.deleteIfExists(empty);
            Files.deleteIfExists(fake);
            Files.deleteIfExists(corrupt);
        }
    }
}
