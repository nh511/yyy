package local.yyy.accounts;

import static org.assertj.core.api.Assertions.*;

import io.minio.errors.ErrorResponseException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;

class UploadCompensationIT {
    static final byte[] PNG = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
    @TempDir Path temp;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void preservesOnlyCommittedObjects(boolean committed) throws Exception {
        String url = System.getenv("YYY_TEST_DB_URL");
        assertThat(url).matches("jdbc:mysql://127\\.0\\.0\\.1:3307/yyy_t001_test(?:\\?.*)?");
        assertThat(System.getenv("YYY_STORAGE_ENDPOINT")).isEqualTo("http://127.0.0.1:9000");
        assertThat(System.getenv("YYY_STORAGE_BUCKET")).isEqualTo("yyy-uploads-test");
        var ds = new DriverManagerDataSource(url, System.getenv("YYY_TEST_DB_USER"), System.getenv("YYY_TEST_DB_PASSWORD"));
        var db = new JdbcTemplate(ds);
        var storage = new MinioObjectStorage(new StorageProperties(System.getenv("YYY_STORAGE_ENDPOINT"),
            System.getenv("YYY_STORAGE_ACCESS_KEY"), System.getenv("YYY_STORAGE_SECRET_KEY"), "yyy-uploads-test"));
        String name = "comp_" + UUID.randomUUID().toString().substring(0, 8);
        db.update("INSERT INTO users (username,password_hash) VALUES (?,?)", name, new Credentials().hash(UUID.randomUUID().toString()));
        long owner = db.queryForObject("SELECT id FROM users WHERE username=?", Long.class, name);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var observed = new String[1];
        var faultDb = new JdbcTemplate(ds) {
            @Override public int update(String sql, Object... args) {
                if (!sql.startsWith("UPDATE uploads SET storage_state='READY'")) return super.update(sql, args);
                String key = "original/" + args[0];
                try (var object = storage.get(key)) {
                    assertThat(object.readAllBytes()).isEqualTo(PNG);
                } catch (Exception e) { throw new AssertionError("PUT must complete before the DB fault", e); }
                observed[0] = key;
                tx.executeWithoutResult(status -> {
                    assertThat(db.update(sql, args)).isOne();
                    if (!committed) status.setRollbackOnly();
                });
                throw new DataAccessResourceFailureException("Injected failed finalize response");
            }
        };
        var uploads = new UploadService(faultDb, storage, temp.toString());
        try {
            assertThatThrownBy(() -> uploads.save(owner, new MockMultipartFile("file", "synthetic.png", "image/png", PNG)))
                .isInstanceOf(UploadService.StorageFailure.class);
            assertThat(observed[0]).isNotNull();
            assertThat(uploads.list(owner)).hasSize(committed ? 1 : 0);
            assertThat(db.queryForList("SELECT storage_state FROM uploads WHERE owner_user_id=?", String.class, owner))
                .containsExactlyElementsOf(committed ? java.util.List.of("READY") : java.util.List.of());
            if (committed) {
                try (var object = storage.get(observed[0])) { assertThat(object.readAllBytes()).isEqualTo(PNG); }
            } else {
                assertThatThrownBy(() -> { try (var ignored = storage.get(observed[0])) {} })
                    .isInstanceOfSatisfying(ErrorResponseException.class, e -> assertThat(e.errorResponse().code()).isEqualTo("NoSuchKey"));
            }
            assertThat(temp).isEmptyDirectory();
        } finally {
            if (observed[0] != null) storage.remove(observed[0]);
            db.update("DELETE FROM uploads WHERE owner_user_id=?", owner);
            db.update("DELETE FROM users WHERE id=?", owner);
        }
    }
}
