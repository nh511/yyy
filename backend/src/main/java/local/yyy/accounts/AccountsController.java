package local.yyy.accounts;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class AccountsController {
    private final Credentials passwords = new Credentials();
    private final LoginLimit limit = new LoginLimit(Clock.systemUTC());
    private final JdbcTemplate db;
    private final HttpSessionSecurityContextRepository contexts;
    private final CookieCsrfTokenRepository csrfTokens;

    AccountsController(JdbcTemplate db, HttpSessionSecurityContextRepository contexts, CookieCsrfTokenRepository csrfTokens) {
        this.db = db;
        this.contexts = contexts;
        this.csrfTokens = csrfTokens;
    }

    record Input(String username, String password) {}
    record User(long id, String username) {}
    record UserResponse(User user) {}
    record Stored(long id, String hash) {}
    record ApiError(String code, String message) {}

    @GetMapping("/health") Map<String, String> health() { return Map.of("status", "UP"); }

    @GetMapping("/auth/csrf") ResponseEntity<Void> csrf(CsrfToken token) {
        token.getToken();
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/auth/register", consumes = "application/json") ResponseEntity<?> register(@RequestBody Input input) {
        String username = Credentials.username(input.username());
        if (username == null || !Credentials.validPassword(input.password())) return invalid();
        String hash = passwords.hash(input.password());
        var key = new GeneratedKeyHolder();
        try {
            db.update(connection -> {
                PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO users (username, password_hash) VALUES (?, ?)", Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, username);
                ps.setString(2, hash);
                return ps;
            }, key);
        } catch (DuplicateKeyException ignored) {
            return error(409, "USERNAME_TAKEN", "用户名已被使用。");
        }
        return ResponseEntity.status(201).body(new UserResponse(new User(key.getKey().longValue(), username)));
    }

    @PostMapping(path = "/auth/login", consumes = "application/json") ResponseEntity<?> login(@RequestBody Input input,
            HttpServletRequest req, HttpServletResponse res) {
        String username = Credentials.username(input.username());
        var key = new LoginLimit.Key(username == null ? "" : username, req.getRemoteAddr());
        if (limit.reserve(key) == null) return error(429, "RATE_LIMITED", "尝试次数过多，请稍后重试。");
        if (username == null || !Credentials.validPassword(input.password())) return badLogin();
        Stored row = db.query("SELECT id, password_hash FROM users WHERE username = ?",
            (rs, index) -> new Stored(rs.getLong(1), rs.getString(2)), username).stream().findFirst().orElse(null);
        if (!passwords.matches(input.password(), row == null ? null : row.hash())) return badLogin();
        limit.clear(key);
        var previous = req.getSession(false);
        if (previous != null) previous.invalidate();
        req.getSession(true).setAttribute(AccountSecurity.LOGIN_TIME, System.currentTimeMillis());
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccountIdentity(row.id(), username), null, List.of()));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, req, res);
        csrfTokens.saveToken(null, req, res);
        return ResponseEntity.ok(new UserResponse(new User(row.id(), username)));
    }

    @PostMapping("/auth/logout") ResponseEntity<Void> logout(HttpServletRequest req, HttpServletResponse res) {
        var session = req.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
        csrfTokens.saveToken(null, req, res);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me") UserResponse me(@AuthenticationPrincipal AccountIdentity identity) {
        return new UserResponse(new User(identity.id(), identity.username()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, org.springframework.web.HttpMediaTypeNotSupportedException.class})
    ResponseEntity<ApiError> invalid() { return error(400, "INVALID_INPUT", "请检查用户名和密码格式。"); }

    private ResponseEntity<ApiError> badLogin() { return error(401, "INVALID_CREDENTIALS", "用户名或密码不正确。"); }

    private ResponseEntity<ApiError> error(int status, String code, String message) {
        return ResponseEntity.status(status).body(new ApiError(code, message));
    }
}
