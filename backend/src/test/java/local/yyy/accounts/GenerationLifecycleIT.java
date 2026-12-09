package local.yyy.accounts;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.minio.errors.ErrorResponseException;
import java.io.InputStream;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;

class GenerationLifecycleIT {
    @TempDir Path temp;
    DriverManagerDataSource ds;
    JdbcTemplate db;
    DataSourceTransactionManager manager;
    MinioObjectStorage storage;
    GenerationDeletion deletion;
    long owner;

    @BeforeEach void setup() {
        String url = System.getenv("YYY_TEST_DB_URL");
        assertThat(url).matches("jdbc:mysql://127\\.0\\.0\\.1:3307/yyy_t001_test(?:\\?.*)?");
        assertThat(System.getenv("YYY_STORAGE_ENDPOINT")).isEqualTo("http://127.0.0.1:9000");
        assertThat(System.getenv("YYY_STORAGE_BUCKET")).isEqualTo("yyy-uploads-test");
        ds = new DriverManagerDataSource(url, System.getenv("YYY_TEST_DB_USER"), System.getenv("YYY_TEST_DB_PASSWORD"));
        db = new JdbcTemplate(ds);
        manager = new DataSourceTransactionManager(ds);
        storage = new MinioObjectStorage(new StorageProperties(System.getenv("YYY_STORAGE_ENDPOINT"),
            System.getenv("YYY_STORAGE_ACCESS_KEY"), System.getenv("YYY_STORAGE_SECRET_KEY"), "yyy-uploads-test"));
        deletion = new GenerationDeletion(db, storage, manager);
        String name = "life_" + UUID.randomUUID().toString().substring(0, 8);
        db.update("INSERT INTO users(username,password_hash) VALUES (?,?)", name, new Credentials().hash(UUID.randomUUID().toString()));
        owner = db.queryForObject("SELECT id FROM users WHERE username=?", Long.class, name);
    }

    @AfterEach void cleanupFixtures() {
        if (owner == 0) return;
        for (var id : db.queryForList("SELECT id FROM uploads WHERE owner_user_id=?", String.class, owner)) deletion.delete(owner, id);
        for (var pending : deletion.list(owner)) deletion.delete(owner, pending.uploadId());
        db.update("DELETE FROM users WHERE id=?", owner);
    }

    @Test void queuedDeletionAndCancellationNeverWriteStages() throws Exception {
        var service = service(db);
        String upload = upload(), id = submit(service, upload);
        String otherUpload = upload(), other = submit(service, otherUpload);
        assertThat(service.cancel(owner, other).status()).isEqualTo("CANCELLED");
        assertThat(deletion.delete(owner, upload)).isTrue();
        assertGone(upload, id);
        assertThat(service.find(owner, other).completedStages()).isZero();
        assertThatThrownBy(() -> service.story(owner, other)).isInstanceOf(GenerationService.NotReady.class);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void blocksLateStageWriteAfterDeleteOrCancel(boolean delete) throws Exception {
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var accepted = new AtomicInteger(-1);
        var gate = new JdbcTemplate(ds) {
            @Override public int update(String sql, Object... args) {
                if (!sql.startsWith("UPDATE generation_jobs SET lease_until=")) return super.update(sql, args);
                entered.countDown();
                try {
                    if (!resume.await(6, TimeUnit.SECONDS)) throw new IllegalStateException("Test did not release worker");
                    int rows = super.update(sql, args);
                    accepted.set(rows);
                    return rows;
                } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                finally { finished.countDown(); }
            }
        };
        var service = service(gate);
        String upload = upload(), id = submit(service, upload);
        service.start();
        try {
            assertThat(entered.await(8, TimeUnit.SECONDS)).isTrue();
            assertThat(service.find(owner, id).status()).isEqualTo("RUNNING");
            if (delete) assertThat(deletion.delete(owner, upload)).isTrue();
            else assertThat(service.cancel(owner, id).status()).isEqualTo("CANCEL_REQUESTED");
            resume.countDown();
            assertThat(finished.await(8, TimeUnit.SECONDS)).isTrue();
            assertThat(accepted.get()).isZero();
            if (delete) assertGone(upload, id);
            else {
                await(service, id, "CANCELLED");
                assertThat(service.find(owner, id).completedStages()).isZero();
                assertThatThrownBy(() -> service.story(owner, id)).isInstanceOf(GenerationService.NotReady.class);
            }
        } finally { resume.countDown(); service.stop(); }
    }

    @Test void restartedWorkersRecoverExpiredClaimAndKeepQueuedWork() throws Exception {
        var entered = new CountDownLatch(1);
        var gate = new JdbcTemplate(ds) {
            @Override public int update(String sql, Object... args) {
                if (!sql.startsWith("UPDATE generation_jobs SET lease_until=") || !"PLAN".equals(args[2])) return super.update(sql, args);
                entered.countDown();
                try { Thread.sleep(10_000); throw new AssertionError("Worker was not interrupted"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); return 0; }
            }
        };
        var original = service(gate);
        String first = submit(original, upload()), queued = submit(original, upload());
        original.start();
        Process restarted = null, contender = null;
        try {
            assertThat(entered.await(8, TimeUnit.SECONDS)).isTrue();
            Timestamp analysis = stageTime(first, "ANALYSIS"), feature = stageTime(first, "FEATURE_CARD");
            String token = db.queryForObject("SELECT execution_token FROM generation_jobs WHERE id=?", String.class, first);
            db.update("UPDATE generation_jobs SET lease_until=TIMESTAMPADD(SECOND,60,CURRENT_TIMESTAMP(6)) WHERE id=?", first);
            original.stop();
            restarted = startProcess("restart.log");
            contender = startProcess("contender.log");
            awaitReady(restarted, "restart.log");
            awaitReady(contender, "contender.log");
            assertThat(db.queryForObject("SELECT execution_token FROM generation_jobs WHERE id=?", String.class, first)).isEqualTo(token);
            assertThat(original.find(owner, queued).status()).isEqualTo("QUEUED");
            db.update("UPDATE generation_jobs SET lease_until=TIMESTAMPADD(SECOND,-1,CURRENT_TIMESTAMP(6)) WHERE id=?", first);
            await(original, first, "SUCCEEDED");
            await(original, queued, "SUCCEEDED");
            assertThat(stageTime(first, "ANALYSIS")).isEqualTo(analysis);
            assertThat(stageTime(first, "FEATURE_CARD")).isEqualTo(feature);
            assertThat(stageTime(first, "READY")).isBefore(stageTime(queued, "ANALYSIS"));
            assertThat(original.find(owner, first).completedStages()).isEqualTo(7);
            assertThat(original.find(owner, queued).completedStages()).isEqualTo(7);
        } finally {
            original.stop();
            stopProcess(contender);
            stopProcess(restarted);
        }
    }

    private Process startProcess(String log) throws Exception {
        var jar = Path.of("target", "accounts-0.1.0.jar").toAbsolutePath();
        assertThat(jar).isRegularFile();
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(),
            "-jar", jar.toString(), "--server.port=0").redirectErrorStream(true).redirectOutput(temp.resolve(log).toFile());
        process.environment().put("YYY_DB_URL", System.getenv("YYY_TEST_DB_URL"));
        process.environment().put("YYY_DB_USER", System.getenv("YYY_TEST_DB_USER"));
        process.environment().put("YYY_DB_PASSWORD", System.getenv("YYY_TEST_DB_PASSWORD"));
        return process.start();
    }

    private void awaitReady(Process process, String log) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        var path = temp.resolve(log);
        while (process.isAlive() && System.nanoTime() < end) {
            if (java.nio.file.Files.readString(path).contains("Started AccountsApplication")) return;
            Thread.sleep(100);
        }
        fail("Local worker did not start; see " + path);
    }

    private void stopProcess(Process process) throws InterruptedException {
        if (process != null && process.isAlive()) {
            process.destroy();
            if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
        }
    }

    @Test void retriesFailedSuffixOnceAndPreservesCommittedPrefix() throws Exception {
        var fail = new AtomicBoolean(true);
        var faultDb = new JdbcTemplate(ds) {
            @Override public int update(String sql, Object... args) {
                if (sql.startsWith("INSERT INTO generation_stage_results") && "SCRIPT".equals(args[1]) && fail.getAndSet(false))
                    throw new DataAccessResourceFailureException("Injected stage write failure");
                return super.update(sql, args);
            }
        };
        var service = service(faultDb);
        String upload = upload(), id = submit(service, upload);
        service.start();
        try {
            await(service, id, "FAILED");
            assertThat(service.find(owner, id).completedStages()).isEqualTo(3);
            var analysis = stageTime(id, "ANALYSIS");
            db.update("UPDATE generation_stage_results SET result_json=JSON_OBJECT('invalid',true) WHERE job_id=? AND stage='PLAN'", id);
            var invalid = stageTime(id, "PLAN");
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = pool.submit(() -> service.retry(owner, id, 1));
                var replay = pool.submit(() -> service.retry(owner, id, 1));
                assertThat(List.of(first.get().attemptNumber(), replay.get().attemptNumber())).containsExactly(2, 2);
            }
            await(service, id, "SUCCEEDED");
            assertThat(service.retry(owner, id, 1).attemptNumber()).isEqualTo(2);
            assertThat(stageTime(id, "ANALYSIS")).isEqualTo(analysis);
            assertThat(stageTime(id, "PLAN")).isAfter(invalid);
            assertThat(service.find(owner, id).completedStages()).isEqualTo(7);
        } finally { service.stop(); }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void directedCorrectionsPersistAndNeverBypassTheVersionBudget(boolean unresolved) throws Exception {
        var mapper = new ObjectMapper();
        var target = new java.util.concurrent.atomic.AtomicReference<String>();
        var injected = new JdbcTemplate(ds) {
            @Override public int update(String sql, Object... args) {
                if (sql.startsWith("INSERT INTO generation_stage_results") && target.get().equals(args[0]) && "SCRIPT".equals(args[1])) {
                    try {
                        var envelope = mapper.readTree((String) args[2]);
                        var draft = (com.fasterxml.jackson.databind.node.ObjectNode) envelope.path("data");
                        draft.putNull("title");
                        ((com.fasterxml.jackson.databind.node.ObjectNode) draft.at("/scenes/4")).putNull("event");
                        if (unresolved) ((com.fasterxml.jackson.databind.node.ObjectNode) draft.at("/scenes/0/lines/1")).put("text", "已确认事实");
                        args[2] = mapper.writeValueAsString(envelope);
                    } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new AssertionError(e); }
                }
                return super.update(sql, args);
            }
        };
        var service = service(injected);
        String upload = upload(), id = submit(service, upload);
        target.set(id);
        service.start();
        try {
            await(service, id, "FAILED");
            assertThat(service.find(owner, id).errorCode()).isEqualTo("QUALITY_NOT_MET");
            var initial = service.quality(owner, id);
            assertThat(initial.reports()).extracting(GenerationService.QualityReport::type).containsExactly("RULE_CHECK", "MOCK_SEMANTIC_CHECK");
            String plan = result(id, "PLAN"), facts = result(id, "ANALYSIS");
            var draft = mapper.readTree(result(id, "SCRIPT")).path("data").deepCopy();
            assertThatThrownBy(() -> service.correct(owner, id, 2, List.of("SOURCE_MISMATCH"))).isInstanceOf(GenerationService.InvalidQualityCorrection.class);
            assertThat(service.correct(owner, id, 2, List.of("MISSING_TITLE")).qualityCorrectionCount()).isOne();
            assertThatThrownBy(() -> service.correct(owner, id, 2, List.of("MISSING_EVENT_BEAT"))).isInstanceOf(GenerationService.NotReady.class);
            assertThatThrownBy(() -> service.story(owner, id)).isInstanceOf(GenerationService.NotReady.class);
            var afterOne = service.quality(owner, id);
            assertThat(afterOne.reports().get(2).beforeSummary().path("titlePresent").asBoolean()).isFalse();
            assertThat(afterOne.reports().get(2).afterSummary().path("titlePresent").asBoolean()).isTrue();
            assertThat(service.correct(owner, id, 5, List.of("MISSING_EVENT_BEAT")).qualityCorrectionCount()).isEqualTo(2);
            assertThat(service.find(owner, id).attemptNumber()).isOne();
            assertThat(result(id, "PLAN")).isEqualTo(plan);
            assertThat(result(id, "ANALYSIS")).isEqualTo(facts);
            ((com.fasterxml.jackson.databind.node.ObjectNode) draft).put("title", "灯下未完的故事");
            ((com.fasterxml.jackson.databind.node.ObjectNode) draft.at("/scenes/4")).put("event", "starfire");
            assertThat(mapper.readTree(result(id, "SCRIPT")).path("data")).isEqualTo(draft);
            if (unresolved) {
                assertThatThrownBy(() -> service.correct(owner, id, 8, List.of("MISSING_TITLE"))).isInstanceOf(GenerationService.QualityLimit.class);
                assertThat(service.retry(owner, id, 1).attemptNumber()).isEqualTo(2);
                await(service, id, "FAILED");
                assertThat(service.quality(owner, id).correctionCount()).isEqualTo(2);
                assertThat(service.find(owner, id).errorCode()).isEqualTo("QUALITY_NOT_MET");
                assertThatThrownBy(() -> service.story(owner, id)).isInstanceOf(GenerationService.NotReady.class);
                assertThat(db.queryForObject("SELECT COUNT(*) FROM generation_stories WHERE job_id=?", Integer.class, id)).isZero();
            } else {
                await(service, id, "SUCCEEDED");
                assertThat(service.story(owner, id)).isEqualTo(GenerationService.buildStory());
                assertThat(service.quality(owner, id).reports().getLast().passed()).isTrue();
            }
            assertThat(deletion.delete(owner, upload)).isTrue();
            assertGone(upload, id);
        } finally { service.stop(); }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void cleanupFailureIsDurableAndRestartCompensates(boolean databaseFailsAfterRemove) throws Exception {
        var service = service(db);
        String upload = upload(), id = submit(service, upload);
        db.update("UPDATE generation_jobs SET status='FAILED' WHERE id=?", id);
        var failDb = new JdbcTemplate(ds) {
            @Override public int update(String sql, Object... args) {
                if (sql.startsWith("DELETE FROM generation_deletions")) throw new DataAccessResourceFailureException("Injected DB finalization failure");
                return super.update(sql, args);
            }
        };
        var brokenStorage = new ObjectStorage() {
            public InputStream get(String key) throws Exception { return storage.get(key); }
            public void put(String key, Path file, String type, long size) throws Exception { storage.put(key, file, type, size); }
            public void remove(String key) throws Exception { throw new java.io.IOException("Injected delete failure before MinIO request"); }
        };
        var broken = databaseFailsAfterRemove ? new GenerationDeletion(failDb, storage, manager) : new GenerationDeletion(db, brokenStorage, manager);
        if (databaseFailsAfterRemove) {
            assertThatThrownBy(() -> broken.delete(owner, upload)).isInstanceOf(DataAccessResourceFailureException.class);
            assertMissingObject(upload);
        } else {
            assertThat(broken.delete(owner, upload)).isFalse();
            assertThat(deletion.list(owner).getFirst().errorCode()).isEqualTo("STORAGE_DELETE_FAILED");
            try (var object = storage.get("original/" + upload)) { assertThat(object.readAllBytes()).isEqualTo(UploadCompensationIT.PNG); }
        }
        assertThat(deletion.list(owner)).hasSize(1);
        assertThat(service.find(owner, id)).isNull();
        assertThatThrownBy(() -> submit(service, upload)).isInstanceOf(GenerationService.NotFound.class);
        new GenerationDeletion(db, storage, manager).recover();
        assertGone(upload, id);
    }

    private GenerationService service(JdbcTemplate jdbc) { return new GenerationService(jdbc, new ObjectMapper(), manager); }
    private String upload() {
        return new UploadService(db, storage, temp.toString()).save(owner,
            new MockMultipartFile("file", "synthetic.png", "image/png", UploadCompensationIT.PNG)).id();
    }
    private String submit(GenerationService service, String upload) { return service.submit(owner, upload, "MOCK").job().id(); }
    private Timestamp stageTime(String id, String stage) {
        return db.queryForObject("SELECT completed_at FROM generation_stage_results WHERE job_id=? AND stage=?", Timestamp.class, id, stage);
    }
    private String result(String id, String stage) {
        return db.queryForObject("SELECT result_json FROM generation_stage_results WHERE job_id=? AND stage=?", String.class, id, stage);
    }
    private void await(GenerationService service, String id, String status) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        while (!status.equals(service.find(owner, id).status()) && System.nanoTime() < end) Thread.sleep(40);
        assertThat(service.find(owner, id).status()).isEqualTo(status);
    }
    private void assertGone(String upload, String id) throws Exception {
        for (String table : List.of("generation_stage_results", "generation_stories", "generation_quality_reports"))
            assertThat(db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE job_id=?", Integer.class, id)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM generation_jobs WHERE upload_id=?", Integer.class, upload)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM uploads WHERE id=?", Integer.class, upload)).isZero();
        assertThat(deletion.list(owner)).isEmpty();
        assertMissingObject(upload);
    }
    private void assertMissingObject(String upload) {
        assertThatThrownBy(() -> { try (var stream = storage.get("original/" + upload)) { stream.read(); } })
            .isInstanceOfSatisfying(ErrorResponseException.class, e -> assertThat(e.errorResponse().code()).isEqualTo("NoSuchKey"));
    }
}
