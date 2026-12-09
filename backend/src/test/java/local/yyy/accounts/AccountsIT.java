package local.yyy.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

class AccountsIT {
    private static ServletWebServerApplicationContext app;
    private int port;
    private JdbcTemplate db;
    private ObjectMapper json;
    private static HttpClient http;
    private static final String REGISTER = "/api/auth/register", LOGIN = "/api/auth/login", LOGOUT = "/api/auth/logout", ME = "/api/me";
    private static final String PASS = UUID.randomUUID().toString();
    private static String name() { return "it_" + UUID.randomUUID().toString().replace("-", "").substring(0, 22); }

    @BeforeAll static void start() {
        String url = System.getenv("YYY_TEST_DB_URL");
        if (url == null || !url.matches("jdbc:mysql://127\\.0\\.0\\.1:3307/yyy_t001_test(?:\\?.*)?")) {
            throw new IllegalStateException("The integration test requires the dedicated loopback MySQL test database.");
        }
        app = (ServletWebServerApplicationContext) SpringApplication.run(AccountsApplication.class,
            "--server.port=0", "--spring.datasource.url=${YYY_TEST_DB_URL}",
            "--spring.datasource.username=${YYY_TEST_DB_USER}", "--spring.datasource.password=${YYY_TEST_DB_PASSWORD}");
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterAll static void stop() {
        if (http != null) http.close();
        if (app != null) app.close();
    }

    @BeforeEach void bind() {
        port = app.getWebServer().getPort();
        db = app.getBean(JdbcTemplate.class);
        json = app.getBean(ObjectMapper.class);
    }

    @Test void mysqlMigrationsAndRegistration() throws Exception {
        assertThat(db.queryForObject("SELECT DATABASE()", String.class)).isEqualTo("yyy_t001_test");
        assertThat(db.queryForObject("SELECT VERSION()", String.class)).startsWith("8.4.");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success AND version IN ('1','2')", Integer.class)).isEqualTo(2);
        String username = name();
        var registered = write(REGISTER, "  " + username.toUpperCase(java.util.Locale.ROOT) + " ", PASS, null);
        assertThat(registered.statusCode()).isEqualTo(201);
        assertThat(read(registered).at("/user/username").asText()).isEqualTo(username);
        assertThat(read(registered).at("/user").size()).isEqualTo(2);
        assertThat(cookie(registered, "YYY_SESSION")).isNull();
        assertThat(write(REGISTER, username, PASS, null).statusCode()).isEqualTo(409);
        assertThat(read(write(REGISTER, "no", "tiny", null)).get("code").asText()).isEqualTo("INVALID_INPUT");
        String hash = db.queryForObject("SELECT password_hash FROM users WHERE username = ?", String.class, username);
        assertThat(hash).startsWith("$2a$12$").isNotEqualTo(PASS);
        assertThat(new Credentials().matches(PASS, hash)).isTrue();
        assertThat(registered.body()).doesNotContain(hash, PASS);
        assertThat(write(LOGIN, username, PASS, null).statusCode()).isEqualTo(200);
    }

    @Test void identitiesRefreshRotationLogoutAndNoTrustInClientId() throws Exception {
        assertThat(get(ME, null).statusCode()).isEqualTo(401);
        String a = name(), b = name();
        String first = userSession(a), second = userSession(b);
        long firstId = read(get(ME, first)).at("/user/id").asLong();
        assertThat(read(get(ME + "?id=" + firstId + "&username=" + a, second)).at("/user/username").asText()).isEqualTo(b);
        assertThat(read(get(ME, first)).at("/user/username").asText()).isEqualTo(a);
        var changed = write(LOGIN, b, PASS, first);
        String rotated = cookie(changed, "YYY_SESSION");
        assertThat(rotated).isNotNull().isNotEqualTo(first).isNotEqualTo(second);
        assertThat(get(ME, first).statusCode()).isEqualTo(401);
        assertThat(read(get(ME, rotated)).at("/user/username").asText()).isEqualTo(b);
        assertThat(write(LOGOUT, null, null, rotated).statusCode()).isEqualTo(204);
        assertThat(get(ME, rotated).statusCode()).isEqualTo(401);
        assertThat(write(LOGOUT, null, null, rotated).statusCode()).isEqualTo(204);
        assertThat(get(ME, second).statusCode()).isEqualTo(200);
    }

    @Test void enforcesExpiryAndCookieAttributes() throws Exception {
        String a = name();
        assertThat(write(REGISTER, a, PASS, null).statusCode()).isEqualTo(201);
        var loggedIn = write(LOGIN, a, PASS, null);
        String session = cookie(loggedIn, "YYY_SESSION");
        String setCookie = loggedIn.headers().allValues("Set-Cookie").stream().filter(s -> s.startsWith("YYY_SESSION=")).findFirst().orElseThrow();
        assertThat(setCookie).contains("Path=/", "HttpOnly", "SameSite=Lax").doesNotContain("Max-Age=", "Expires=", "Domain=", "Secure");
        assertThat(get(ME, session).headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(db.queryForObject("SELECT MAX_INACTIVE_INTERVAL FROM SPRING_SESSION WHERE SESSION_ID=?", Integer.class, sessionId(session))).isEqualTo(1800);
        db.update("UPDATE SPRING_SESSION SET LAST_ACCESS_TIME=?, EXPIRY_TIME=? WHERE SESSION_ID=?", 0L, 0L, sessionId(session));
        assertThat(get(ME, session).statusCode()).isEqualTo(401);
        String absolute = cookie(write(LOGIN, a, PASS, null), "YYY_SESSION");
        var bytes = new java.io.ByteArrayOutputStream();
        try (var out = new java.io.ObjectOutputStream(bytes)) { out.writeObject(System.currentTimeMillis() - 28_801_000L); }
        assertThat(db.update("UPDATE SPRING_SESSION_ATTRIBUTES SET ATTRIBUTE_BYTES=? WHERE ATTRIBUTE_NAME=? " +
            "AND SESSION_PRIMARY_ID=(SELECT PRIMARY_ID FROM SPRING_SESSION WHERE SESSION_ID=?)", bytes.toByteArray(), AccountSecurity.LOGIN_TIME, sessionId(absolute))).isOne();
        assertThat(get(ME, absolute).statusCode()).isEqualTo(401);
    }

    @Test void blocksCsrfAndForeignOrigins() throws Exception {
        String token = cookie(get("/api/auth/csrf", null), "XSRF-TOKEN");
        String body = json.writeValueAsString(Map.of("username", name(), "password", PASS));
        assertThat(request(REGISTER, "POST", body, token, null, null).statusCode()).isEqualTo(403);
        assertThat(request(REGISTER, "POST", body, token, "invalid", null).statusCode()).isEqualTo(403);
        var foreign = request(REGISTER, "POST", body, token, token.substring(token.indexOf('=') + 1), "http://foreign.invalid");
        assertThat(foreign.statusCode()).isEqualTo(403);
        assertThat(foreign.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        var preflight = http.send(HttpRequest.newBuilder(URI.create(base() + REGISTER)).timeout(Duration.ofSeconds(5))
            .header("Origin", "http://foreign.invalid").header("Access-Control-Request-Method", "POST")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(preflight.statusCode()).isEqualTo(403);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
    }

    @Test void uniformFailuresAndRealLoginRateLimit() throws Exception {
        String a = name();
        assertThat(write(REGISTER, a, PASS, null).statusCode()).isEqualTo(201);
        var unknown = write(LOGIN, name(), PASS, null);
        for (int i = 0; i < 5; i++) {
            var bad = write(LOGIN, a, UUID.randomUUID().toString(), null);
            assertThat(bad.statusCode()).isEqualTo(401);
            assertThat(bad.body()).isEqualTo(unknown.body());
        }
        assertThat(write(LOGIN, a, PASS, null).statusCode()).isEqualTo(429);
    }

    @Test void rejectsInvalidUploadsWithoutWritingMetadata() throws Exception {
        String session = userSession(name());
        long owner = read(get(ME, session)).at("/user/id").asLong();
        String csrf = cookie(get("/api/auth/csrf", session), "XSRF-TOKEN");
        String token = csrf.substring(csrf.indexOf('=') + 1);
        var png = UploadCompensationIT.PNG;
        assertThat(multipart(session + "; " + csrf, null, "image/png", png).statusCode()).isEqualTo(403);
        assertThat(multipart(session + "; " + csrf, "wrong-token", "image/png", png).statusCode()).isEqualTo(403);
        var rejected = java.util.List.of(
            multipart(session + "; " + csrf, token, "image/png"),
            multipart(session + "; " + csrf, token, "image/png", png, png),
            multipart(session + "; " + csrf, token, "image/png", new byte[0]),
            multipart(session + "; " + csrf, token, "image/png", new byte[] {1, 2, 3}),
            multipart(session + "; " + csrf, token, "image/jpeg", png),
            multipart(session + "; " + csrf, token, "image/png", new byte[(int) UploadService.MAX_BYTES + 1]));
        for (var response : rejected) {
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(read(response).get("code").asText()).isEqualTo("INVALID_IMAGE");
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM uploads WHERE owner_user_id=?", Integer.class, owner)).isZero();
    }

    @Test void mockQueuePersistsStagesAndIsolatesOwners() throws Exception {
        String a = userSession(name()), b = userSession(name());
        String csrfA = cookie(get("/api/auth/csrf", a), "XSRF-TOKEN");
        String csrfB = cookie(get("/api/auth/csrf", b), "XSRF-TOKEN");
        String tokenA = csrfA.substring(csrfA.indexOf('=') + 1), tokenB = csrfB.substring(csrfB.indexOf('=') + 1);
        assertThat(System.getenv("YYY_STORAGE_BUCKET")).isEqualTo("yyy-uploads-test");
        var originalA = multipart(a + "; " + csrfA, tokenA, "image/png", UploadCompensationIT.PNG);
        var originalB = multipart(b + "; " + csrfB, tokenB, "image/png", UploadCompensationIT.PNG);
        assertThat(originalA.statusCode()).isEqualTo(201);
        assertThat(originalB.statusCode()).isEqualTo(201);
        String uploadA = read(originalA).at("/upload/id").asText(), uploadB = read(originalB).at("/upload/id").asText();
        long ownerA = read(get(ME, a)).at("/user/id").asLong();
        String path = "/api/generation";
        String dataA = json.writeValueAsString(Map.of("uploadId", uploadA, "mode", "MOCK"));
        String dataB = json.writeValueAsString(Map.of("uploadId", uploadB, "mode", "MOCK"));
        assertThat(get(path, null).statusCode()).isEqualTo(401);
        assertThat(request(path, "POST", dataA, a + "; " + csrfA, null, null).statusCode()).isEqualTo(403);
        assertThat(request(path, "POST", dataA, b + "; " + csrfB, tokenB, null).statusCode()).isEqualTo(404);
        assertThat(request(path, "POST", dataA.replace("MOCK", "REAL"), a + "; " + csrfA, tokenA, null).statusCode()).isEqualTo(400);

        // Occupy the database slot using only a test-owned fixture, to inspect queued state without a timing race.
        String hold = UUID.randomUUID().toString();
        db.update("""
            INSERT INTO generation_jobs (id,owner_user_id,upload_id,mode,template_version,status,current_stage,active_slot)
            VALUES (?,?,?,'MOCK','test-slot','RUNNING','ANALYSIS','ACTIVE')
            """, hold, ownerA, uploadA);
        String idA, idB;
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = threads.submit(() -> request(path, "POST", dataA, a + "; " + csrfA, tokenA, null));
            var duplicate = threads.submit(() -> request(path, "POST", dataA, a + "; " + csrfA, tokenA, null));
            var second = threads.submit(() -> request(path, "POST", dataB, b + "; " + csrfB, tokenB, null));
            var firstReply = first.get();
            var duplicateReply = duplicate.get();
            var secondReply = second.get();
            assertThat(List.of(firstReply.statusCode(), duplicateReply.statusCode())).containsExactlyInAnyOrder(202, 200);
            assertThat(secondReply.statusCode()).isEqualTo(202);
            idA = read(firstReply).at("/job/id").asText();
            idB = read(secondReply).at("/job/id").asText();
            assertThat(read(duplicateReply).at("/job/id").asText()).isEqualTo(idA);
            assertThat(read(get(path, b)).get(0).path("id").asText()).isEqualTo(idB);
            assertThat(read(get(path, b)).get(0).path("status").asText()).isEqualTo("QUEUED");
            assertThat(get(path + "/" + idA + "/story", a).statusCode()).isEqualTo(409);
            assertThat(get(path + "/" + idA + "/assets/forest", a).statusCode()).isEqualTo(404);
            assertThat(get(path + "/" + idA + "/story", b).statusCode()).isEqualTo(404);
            assertThat(db.queryForList("SELECT status FROM generation_jobs WHERE id IN (?,?,?) ORDER BY status", String.class, hold, idA, idB))
                .containsExactly("QUEUED", "QUEUED", "RUNNING");
        } finally {
            db.update("DELETE FROM generation_jobs WHERE id=? AND template_version='test-slot'", hold);
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline && db.queryForObject("SELECT COUNT(*) FROM generation_stories WHERE job_id IN (?,?)", Integer.class, idA, idB) != 2) {
            Thread.sleep(60);
        }
        var ordered = db.queryForList("SELECT id FROM generation_jobs WHERE id IN (?,?) ORDER BY created_at,id", String.class, idA, idB);
        assertThat(ordered).hasSize(2);
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM generation_stage_results a JOIN generation_stage_results b ON a.completed_at < b.completed_at
            WHERE a.job_id=? AND a.stage='READY' AND b.job_id=? AND b.stage='ANALYSIS'
            """, Integer.class, ordered.get(0), ordered.get(1))).isOne();
        assertThat(db.queryForList("SELECT stage FROM generation_stage_results WHERE job_id=? ORDER BY completed_at", String.class, idA))
            .containsExactly("ANALYSIS", "FEATURE_CARD", "PLAN", "SCRIPT", "QUALITY", "VISUALS", "READY");
        assertThat(db.queryForObject("SELECT JSON_UNQUOTE(JSON_EXTRACT(result_json,'$.data.imageAnalyzed')) FROM generation_stage_results WHERE job_id=? AND stage='ANALYSIS'", String.class, idA)).isEqualTo("false");
        var published = get(path + "/" + idA + "/story", a);
        assertThat(published.statusCode()).isEqualTo(200);
        assertThat(read(published).path("scenes").size()).isEqualTo(6);
        assertThat(get(path + "/" + idA + "/assets/starfire", a).statusCode()).isEqualTo(200);
        assertThat(get(path + "/" + idA + "/assets/starfire", b).statusCode()).isEqualTo(404);
        assertThat(get(path + "/" + idA + "/assets/unknown", a).statusCode()).isEqualTo(404);
        String quality = path + "/" + idA + "/quality";
        var report = get(quality, a);
        assertThat(report.statusCode()).isEqualTo(200);
        assertThat(report.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(read(report).path("status").asText()).isEqualTo("PASSED");
        assertThat(read(report).at("/reports/0/type").asText()).isEqualTo("RULE_CHECK");
        assertThat(read(report).at("/reports/1/type").asText()).isEqualTo("MOCK_SEMANTIC_CHECK");
        assertThat(get(quality, b).statusCode()).isEqualTo(404);
        String correction = quality + "-corrections", body = "{\"checkNumber\":2,\"issueCodes\":[\"MISSING_TITLE\"]}";
        assertThat(request(correction, "POST", body, a + "; " + csrfA, null, null).statusCode()).isEqualTo(403);
        assertThat(request(correction, "POST", body, b + "; " + csrfB, tokenB, null).statusCode()).isEqualTo(404);
        assertThat(request(correction, "POST", body, a + "; " + csrfA, tokenA, null).statusCode()).isEqualTo(409);
    }

    @Test void lifecycleHttpPreservesPublishedVersionsAndFencesOtherOwners() throws Exception {
        String a = userSession(name()), b = userSession(name());
        String csrfA = cookie(get("/api/auth/csrf", a), "XSRF-TOKEN");
        String csrfB = cookie(get("/api/auth/csrf", b), "XSRF-TOKEN");
        String tokenA = csrfA.split("=", 2)[1], tokenB = csrfB.split("=", 2)[1];
        String cookiesA = a + "; " + csrfA, cookiesB = b + "; " + csrfB;
        String root = "/api/generation";
        var original = multipart(cookiesA, tokenA, "image/png", UploadCompensationIT.PNG);
        assertThat(original.statusCode()).isEqualTo(201);
        String upload = read(original).at("/upload/id").asText();
        String work = root + "/works/" + upload;
        var first = request(root, "POST", json.writeValueAsString(Map.of("uploadId", upload, "mode", "MOCK")), cookiesA, tokenA, null);
        assertThat(first.statusCode()).isEqualTo(202);
        String v1 = read(first).at("/job/id").asText();
        try {
            awaitStatus(v1, "SUCCEEDED");
            for (var action : List.of("regenerate", "retry", "cancel")) {
                assertThat(request(root + "/" + v1 + "/" + action, "POST", action.equals("retry") ? "{\"attemptNumber\":1}" : null, cookiesB, tokenB, null).statusCode()).isEqualTo(404);
            }
            assertThat(request(work, "DELETE", null, cookiesA, null, null).statusCode()).isEqualTo(403);
            assertThat(request(work, "DELETE", null, cookiesB, tokenB, null).statusCode()).isEqualTo(404);
            assertThat(get(root + "/" + v1 + "/assets/forest", b).statusCode()).isEqualTo(404);
            String next = root + "/" + v1 + "/regenerate";
            String v2;
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var x = pool.submit(() -> request(next, "POST", null, cookiesA, tokenA, null));
                var y = pool.submit(() -> request(next, "POST", null, cookiesA, tokenA, null));
                var one = x.get(); var two = y.get();
                assertThat(List.of(one.statusCode(), two.statusCode())).containsExactlyInAnyOrder(202, 200);
                v2 = read(one).at("/job/id").asText();
                assertThat(read(two).at("/job/id").asText()).isEqualTo(v2).isNotEqualTo(v1);
                assertThat(read(one).at("/job/versionNumber").asInt()).isEqualTo(2);
            }
            assertThat(get(root + "/" + v1 + "/story", a).statusCode()).isEqualTo(200);
            awaitStatus(v2, "SUCCEEDED");
            assertThat(read(get(root, a))).hasSize(2);
            assertThat(read(get(root, b))).isEmpty();
            assertThat(get(root + "/" + v2 + "/story", a).statusCode()).isEqualTo(200);
            assertThat(request(work, "DELETE", null, cookiesA, tokenA, null).statusCode()).isEqualTo(204);
            assertThat(get("/api/uploads/" + upload + "/content", a).statusCode()).isEqualTo(404);
            assertThat(get(root + "/" + v1 + "/story", a).statusCode()).isEqualTo(404);
            assertThat(get(root + "/" + v2 + "/assets/forest", a).statusCode()).isEqualTo(404);
            assertThat(read(get(root, a))).isEmpty();
            assertThat(read(get(root + "/deletions", a))).isEmpty();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM generation_stories WHERE job_id IN (?,?)", Integer.class, v1, v2)).isZero();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM generation_stage_results WHERE job_id IN (?,?)", Integer.class, v1, v2)).isZero();
        } finally { request(work, "DELETE", null, cookiesA, tokenA, null); }
    }

    private void awaitStatus(String id, String status) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        String actual;
        do {
            actual = db.queryForObject("SELECT status FROM generation_jobs WHERE id=?", String.class, id);
            if (status.equals(actual)) return;
            Thread.sleep(40);
        } while (System.nanoTime() < deadline);
        assertThat(actual).isEqualTo(status);
    }

    private HttpResponse<String> multipart(String cookies, String token, String mime, byte[]... files) throws Exception {
        String boundary = "t002-" + UUID.randomUUID();
        var body = new java.io.ByteArrayOutputStream();
        for (var file : files) {
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"synthetic\"\r\n"
                + "Content-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            body.write(file);
            body.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        }
        // Include a non-file part so the missing-file case is a valid multipart message.
        if (files.length == 0) body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"other\"\r\n\r\nvalue\r\n")
            .getBytes(StandardCharsets.US_ASCII));
        body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        var request = HttpRequest.newBuilder(URI.create(base() + "/api/uploads")).timeout(Duration.ofSeconds(10))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary).header("Cookie", cookies);
        if (token != null) request.header("X-XSRF-TOKEN", token);
        return http.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
    }

    private String userSession(String name) throws Exception {
        assertThat(write(REGISTER, name, PASS, null).statusCode()).isEqualTo(201);
        var result = write(LOGIN, name, PASS, null);
        assertThat(result.statusCode()).isEqualTo(200);
        return cookie(result, "YYY_SESSION");
    }

    private static String sessionId(String cookie) {
        return new String(Base64.getDecoder().decode(cookie.substring(cookie.indexOf('=') + 1)), StandardCharsets.UTF_8);
    }
    private String base() { return "http://127.0.0.1:" + port; }
    private JsonNode read(HttpResponse<String> response) throws IOException { return json.readTree(response.body()); }
    private static String cookie(HttpResponse<String> response, String name) {
        return response.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith(name + "=")).map(c -> c.split(";", 2)[0]).findFirst().orElse(null);
    }
    private HttpResponse<String> get(String path, String session) throws Exception { return request(path, "GET", null, session, null, null); }
    private HttpResponse<String> write(String path, String username, String password, String session) throws Exception {
        String csrf = cookie(get("/api/auth/csrf", session), "XSRF-TOKEN");
        String cookies = session == null ? csrf : session + "; " + csrf;
        String body = username == null ? null : json.writeValueAsString(Map.of("username", username, "password", password));
        return request(path, "POST", body, cookies, csrf.substring(csrf.indexOf('=') + 1), "http://127.0.0.1:5173");
    }
    private HttpResponse<String> request(String path, String method, String body, String cookie, String csrf, String origin) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base() + path)).timeout(Duration.ofSeconds(5));
        if (body != null) request.header("Content-Type", "application/json");
        if (cookie != null) request.header("Cookie", cookie);
        if (csrf != null) request.header("X-XSRF-TOKEN", csrf);
        if (origin != null) request.header("Origin", origin);
        return http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
