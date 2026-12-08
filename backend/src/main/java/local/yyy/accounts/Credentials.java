package local.yyy.accounts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

final class Credentials {
    private static final Pattern USERNAME = Pattern.compile("[a-zA-Z0-9_]{3,32}");
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(12);
    private final String absentHash = hash("dummy-not-a-user-password");

    static String username(String raw) {
        if (raw == null || raw.length() > 256) return null;
        String trimmed = raw.strip();
        return USERNAME.matcher(trimmed).matches() ? trimmed.toLowerCase(Locale.ROOT) : null;
    }

    static boolean validPassword(String raw) {
        if (raw == null || raw.length() > 256 || !StandardCharsets.UTF_8.newEncoder().canEncode(raw)) return false;
        int length = raw.codePointCount(0, raw.length());
        return length >= 12 && length <= 128;
    }

    String hash(String raw) {
        return bcrypt.encode(material(raw));
    }

    boolean matches(String raw, String hash) {
        return bcrypt.matches(material(raw), hash == null ? absentHash : hash) && hash != null;
    }

    private static String material(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update("yyy-t001-password-v1\0".getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
