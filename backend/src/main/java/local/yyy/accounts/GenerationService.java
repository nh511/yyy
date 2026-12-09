package local.yyy.accounts;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import local.yyy.accounts.MockQuality.Evaluation;
import local.yyy.accounts.MockQuality.Issue;
import local.yyy.accounts.MockQuality.Plan;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
final class GenerationService {
    static final String MODE = "MOCK";
    static final String TEMPLATE = "lantern-v1";
    private static final int MAX_CORRECTIONS = MockQuality.MAX_CORRECTIONS;
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(GenerationService.class);
    private static final List<String> STAGES = List.of("ANALYSIS", "FEATURE_CARD", "PLAN", "SCRIPT", "QUALITY", "VISUALS", "READY");
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        var thread = new Thread(r, "yyy-mock-generation"); thread.setDaemon(true); return thread;
    });

    GenerationService(JdbcTemplate db, ObjectMapper json, PlatformTransactionManager manager) {
        this.db = db;
        this.json = json;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    record Job(String id, String uploadId, String mode, String status, String stage, int completedStages, String errorCode, int versionNumber, int attemptNumber, String qualityStatus, int qualityCorrectionCount) {}
    record Submission(Job job, boolean created) {}
    record Analysis(String format, int width, int height, boolean imageAnalyzed) {}
    record FeatureCard(Analysis observedMetadata, List<String> visualAnchors, Character fictionalCharacter) {}
    record Story(String mode, String version, String title, Character character, List<Scene> scenes) {}
    record Character(String name, String role) {}
    record Scene(String id, String title, String background, String character, String event, List<Line> lines) {}
    record Line(String speaker, String text, String kind) {}
    record QualityReport(String type, String source, boolean passed, List<Issue> issues, JsonNode beforeSummary,
                         JsonNode afterSummary, int checkNumber, int correctionNumber, String ruleVersion, String sceneVersion, String promptVersion) {}
    record QualityView(String status, int correctionCount, int maxCorrections, List<QualityReport> reports) {}

    @PostConstruct void start() { worker.scheduleWithFixedDelay(this::workOnce, 0, 120, TimeUnit.MILLISECONDS); }
    @PreDestroy void stop() { worker.shutdownNow(); }

    Submission submit(long ownerId, String uploadId, String mode) {
        if (!MODE.equals(mode) || !validId(uploadId)) throw new InvalidGeneration();
        return transaction.execute(ignored -> {
            lockUpload(ownerId, uploadId);
            return version(ownerId, uploadId, 1);
        });
    }

    private void lockUpload(long owner, String upload) {
        if (db.queryForList("SELECT id FROM uploads WHERE id=? AND owner_user_id=? AND storage_state='READY' FOR UPDATE", String.class, upload, owner).isEmpty()) throw new NotFound();
    }

    private Submission version(long owner, String upload, int number) {
        var existing = db.queryForList("SELECT id FROM generation_jobs WHERE owner_user_id=? AND upload_id=? AND mode=? AND template_version=? AND version_number=?", String.class, owner, upload, MODE, TEMPLATE, number);
        if (!existing.isEmpty()) return new Submission(find(owner, existing.getFirst()), false);
        String id = UUID.randomUUID().toString();
        db.update("INSERT INTO generation_jobs (id,owner_user_id,upload_id,mode,template_version,status,current_stage,version_number) VALUES (?,?,?,?,?,'QUEUED','ANALYSIS',?)", id, owner, upload, MODE, TEMPLATE, number);
        return new Submission(find(owner, id), true);
    }

    Submission regenerate(long owner, String id) {
        return transaction.execute(ignored -> {
            Job base = requireJob(owner, id);
            lockUpload(owner, base.uploadId());
            base = requireJob(owner, id);
            if (!"SUCCEEDED".equals(base.status())) throw new NotReady();
            return version(owner, base.uploadId(), Math.addExact(base.versionNumber(), 1));
        });
    }

    private Job requireJob(long owner, String id) {
        Job job = find(owner, id);
        if (job == null) throw new NotFound();
        return job;
    }

    Job retry(long owner, String id, int attempt) {
        if (attempt < 1) throw new InvalidGeneration();
        return transaction.execute(ignored -> {
            Job job = requireJob(owner, id);
            lockUpload(owner, job.uploadId());
            db.queryForList("SELECT id FROM generation_jobs WHERE id=? AND owner_user_id=? FOR UPDATE", String.class, id, owner);
            job = requireJob(owner, id);
            if (attempt < job.attemptNumber()) return job;
            if (attempt != job.attemptNumber() || !List.of("FAILED", "CANCELLED").contains(job.status())) throw new NotReady();
            int start = resumeIndex(id, job.stage());
            db.update("UPDATE generation_jobs SET status='QUEUED',current_stage=?,error_code=NULL,attempt_number=attempt_number+1,quality_status=CASE WHEN ? THEN 'PENDING' ELSE quality_status END WHERE id=?", STAGES.get(start), start <= STAGES.indexOf("QUALITY"), id);
            return requireJob(owner, id);
        });
    }

    QualityView quality(long owner, String id) {
        return transaction.execute(ignored -> {
            lockJob(owner, id);
            Job job = requireJob(owner, id);
            return new QualityView(job.qualityStatus(), job.qualityCorrectionCount(), MAX_CORRECTIONS, reports(id));
        });
    }

    private void lockJob(long owner, String id) {
        if (db.queryForList("SELECT id FROM generation_jobs WHERE id=? AND owner_user_id=? FOR UPDATE", String.class, id, owner).isEmpty()) throw new NotFound();
    }

    Job correct(long owner, String id, int checkNumber, List<String> requestedCodes) {
        return transaction.execute(ignored -> {
            lockJob(owner, id);
            Job job = requireJob(owner, id);
            if (!"FAILED".equals(job.status()) || !"QUALITY_NOT_MET".equals(job.qualityStatus())) throw new NotReady();
            if (job.qualityCorrectionCount() >= MAX_CORRECTIONS) throw new QualityLimit();
            if (requestedCodes == null || requestedCodes.isEmpty() || checkNumber < 1) throw new InvalidQualityCorrection();
            int next = nextReportNumber(id);
            if (checkNumber != next - 1) throw new NotReady();
            try {
                var original = readStage(id, "SCRIPT", Story.class);
                var plan = readStage(id, "PLAN", Plan.class);
                var facts = readStage(id, "ANALYSIS", Analysis.class);
                var selected = new LinkedHashSet<>(requestedCodes);
                var allowed = reports(id).stream().filter(r -> r.checkNumber() == checkNumber || r.checkNumber() == checkNumber - 1)
                    .flatMap(r -> r.issues().stream()).filter(Issue::correctable).toList();
                var targets = MockQuality.check(facts, plan, original).issues().stream()
                    .filter(i -> i.correctable() && selected.contains(i.code()) && allowed.contains(i)).toList();
                if (!targets.stream().map(Issue::code).collect(java.util.stream.Collectors.toSet()).equals(selected)) throw new InvalidQualityCorrection();
                var corrected = MockQuality.correct(original, targets);
                var evaluation = MockQuality.check(facts, plan, corrected);
                int count = job.qualityCorrectionCount() + 1;
                insertReport(id, next, "CORRECTION", evaluation.passed(), targets, summary(original), summary(corrected), count);
                insertQualityReports(id, next + 1, evaluation, corrected, count);
                requireChanged(db.update("UPDATE generation_stage_results SET result_json=? WHERE job_id=? AND stage='SCRIPT'", envelope(corrected), id));
                requireChanged(db.update("UPDATE generation_stage_results SET result_json=? WHERE job_id=? AND stage='QUALITY'", envelope(qualityMarker(evaluation)), id));
                requireChanged(db.update("UPDATE generation_jobs SET status=?,current_stage=?,error_code=?,quality_status=?,quality_correction_count=? WHERE id=? AND status='FAILED'",
                    evaluation.passed() ? "QUEUED" : "FAILED", evaluation.passed() ? "VISUALS" : "QUALITY", evaluation.passed() ? null : "QUALITY_NOT_MET",
                    evaluation.passed() ? "PASSED" : "QUALITY_NOT_MET", count, id));
                return requireJob(owner, id);
            } catch (JsonProcessingException e) { throw new DataAccessException("Invalid quality correction input", e) {}; }
        });
    }

    private List<QualityReport> reports(String id) {
        return db.query("SELECT report_type,source,passed,issues_json,before_summary,after_summary,check_number,correction_number,rule_version,scene_version,prompt_version FROM generation_quality_reports WHERE job_id=? ORDER BY check_number",
            (rs, n) -> {
                try {
                    return new QualityReport(rs.getString(1), rs.getString(2), rs.getBoolean(3),
                        json.readValue(rs.getString(4), json.getTypeFactory().constructCollectionType(List.class, Issue.class)),
                        rs.getString(5) == null ? null : json.readTree(rs.getString(5)),
                        rs.getString(6) == null ? null : json.readTree(rs.getString(6)), rs.getInt(7), rs.getInt(8), rs.getString(9), rs.getString(10), rs.getString(11));
                } catch (JsonProcessingException e) { throw new DataAccessException("Invalid quality report", e) {}; }
            }, id);
    }

    private int nextReportNumber(String id) {
        return db.queryForObject("SELECT COALESCE(MAX(check_number),0)+1 FROM generation_quality_reports WHERE job_id=?", Integer.class, id);
    }

    private void insertReport(String id, int number, String type, boolean passed, List<Issue> issues,
                              JsonNode before, JsonNode after, int correction) {
        try {
            db.update("INSERT INTO generation_quality_reports (job_id,check_number,report_type,source,passed,issues_json,before_summary,after_summary,rule_version,scene_version,prompt_version,correction_number) VALUES (?,?,?,'MOCK',?,?,?,?,?,?,?,?)",
                id, number, type, passed, json.writeValueAsString(issues), before == null ? null : json.writeValueAsString(before),
                after == null ? null : json.writeValueAsString(after), MockQuality.RULE_VERSION, MockQuality.SCENE_VERSION, MockQuality.PROMPT_VERSION, correction);
        } catch (JsonProcessingException e) { throw new DataAccessException("Cannot write quality report", e) {}; }
    }

    Job cancel(long owner, String id) {
        return transaction.execute(ignored -> {
            Job job = requireJob(owner, id);
            lockUpload(owner, job.uploadId());
            db.update("UPDATE generation_jobs SET status=CASE WHEN status='QUEUED' THEN 'CANCELLED' ELSE 'CANCEL_REQUESTED' END WHERE id=? AND owner_user_id=? AND status IN ('QUEUED','RUNNING')", id, owner);
            return requireJob(owner, id);
        });
    }

    static boolean validId(String id) { return id != null && id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"); }

    List<Job> list(long ownerId) {
        return db.query(JOB_SELECT + " WHERE g.owner_user_id=? ORDER BY created_at DESC,id DESC", GenerationService::mapJob, ownerId);
    }
    Job find(long ownerId, String id) {
        return db.query(JOB_SELECT + " WHERE g.id=? AND g.owner_user_id=?", GenerationService::mapJob, id, ownerId).stream().findFirst().orElse(null);
    }
    private static final String JOB_SELECT = "SELECT id,upload_id,mode,status,current_stage,error_code,(SELECT COUNT(*) FROM generation_stage_results r WHERE r.job_id=g.id),version_number,attempt_number,quality_status,quality_correction_count FROM generation_jobs g";
    private static Job mapJob(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Job(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(7), rs.getString(6), rs.getInt(8), rs.getInt(9), rs.getString(10), rs.getInt(11));
    }
    Story story(long ownerId, String id) {
        return db.query("""
            SELECT g.status,s.story_json FROM generation_jobs g LEFT JOIN generation_stories s ON s.job_id=g.id
            WHERE g.id=? AND g.owner_user_id=?
            """, (rs, n) -> {
            if (!"SUCCEEDED".equals(rs.getString(1))) throw new NotReady();
            String value = rs.getString(2);
            if (value == null) throw new NotFound();
            return parseStory(value);
        }, id, ownerId).stream().findFirst().orElseThrow(NotFound::new);
    }
    String asset(long ownerId, String id, String key) {
        if (story(ownerId, id).scenes().stream().noneMatch(s -> key.equals(s.background()) || key.equals(s.character()) || key.equals(s.event()))) throw new NotFound();
        return switch (key) {
            case "forest" -> "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1200\" height=\"700\" viewBox=\"0 0 1200 700\"><rect width=\"1200\" height=\"700\" fill=\"#172a32\"/><circle cx=\"920\" cy=\"125\" r=\"80\" fill=\"#f6d89b\"/><path d=\"M0 560 Q180 360 360 560 T720 560 T1080 560 T1440 560 V700 H0Z\" fill=\"#244e4b\"/><path d=\"M0 620 Q220 470 440 620 T880 620 T1320 620 V700 H0Z\" fill=\"#142f38\"/></svg>";
            case "lantern" -> "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"300\" height=\"420\" viewBox=\"0 0 300 420\"><path d=\"M90 80 Q150 10 210 80\" fill=\"none\" stroke=\"#f6d89b\" stroke-width=\"14\"/><path d=\"M65 115 H235 L215 340 Q150 390 85 340Z\" fill=\"#d06c4b\" stroke=\"#f6d89b\" stroke-width=\"10\"/><path d=\"M92 150 H208 V300 H92Z\" fill=\"#ffd989\"/><path d=\"M150 165 V285 M105 225 H195\" stroke=\"#fff3bd\" stroke-width=\"12\"/></svg>";
            case "moon" -> "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1200\" height=\"700\" viewBox=\"0 0 1200 700\"><rect width=\"1200\" height=\"700\" fill=\"#293752\"/><circle cx=\"840\" cy=\"160\" r=\"92\" fill=\"#fff0bd\"/><circle cx=\"875\" cy=\"130\" r=\"92\" fill=\"#293752\"/><path d=\"M0 570 Q240 450 480 570 T960 570 T1440 570 V700 H0Z\" fill=\"#182638\"/></svg>";
            case "starfire" -> "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1200\" height=\"700\" viewBox=\"0 0 1200 700\"><rect width=\"1200\" height=\"700\" fill=\"#193e3e\"/><path d=\"M0 700 L600 330 L1200 700Z\" fill=\"#2d6855\"/><path d=\"M600 80l31 113 113 31-113 31-31 113-31-113-113-31 113-31Z\" fill=\"#f6d89b\"/><path d=\"M250 220h80m-40-40v80m620 15h80m-40-40v80\" stroke=\"#f6d89b\" stroke-width=\"10\"/></svg>";
            default -> throw new NotFound();
        };
    }
    private record Claim(String id, String token, String stage) {}
    private Optional<Claim> claim() {
        db.update("UPDATE generation_jobs SET status=CASE WHEN status='CANCEL_REQUESTED' THEN 'CANCELLED' ELSE 'QUEUED' END, active_slot=NULL, execution_token=NULL, lease_until=NULL WHERE status IN ('RUNNING','CANCEL_REQUESTED') AND lease_until<=CURRENT_TIMESTAMP(6)");
        if (db.queryForObject("SELECT COUNT(*) FROM generation_jobs WHERE active_slot='ACTIVE'", Integer.class) > 0) return Optional.empty();
        var next = db.query("SELECT id FROM generation_jobs WHERE status='QUEUED' ORDER BY created_at,id LIMIT 1", (rs, n) -> rs.getString(1)).stream().findFirst();
        if (next.isEmpty()) return Optional.empty();
        try {
            return transaction.execute(ignored -> {
                String id = next.get(), token = UUID.randomUUID().toString();
                if (db.update("UPDATE generation_jobs SET status='RUNNING',active_slot='ACTIVE',execution_token=?,lease_until=TIMESTAMPADD(SECOND,10,CURRENT_TIMESTAMP(6)) WHERE id=? AND status='QUEUED'", token, id) != 1) return Optional.empty();
                String stage = db.queryForObject("SELECT current_stage FROM generation_jobs WHERE id=?", String.class, id);
                int start = resumeIndex(id, stage);
                db.update("UPDATE generation_jobs SET current_stage=? WHERE id=?", STAGES.get(start), id);
                return Optional.of(new Claim(id, token, STAGES.get(start)));
            });
        } catch (DuplicateKeyException e) { return Optional.empty(); }
    }
    // A missing, invalid or failed stage invalidates its dependent suffix. Committed valid prefix stays untouched.
    private int resumeIndex(String id, String stage) {
        int limit = STAGES.indexOf(stage);
        if (limit < 0) limit = 0;
        int start = 0;
        for (; start < limit; start++) {
            String candidate = STAGES.get(start);
            var rows = db.queryForList("SELECT result_json FROM generation_stage_results WHERE job_id=? AND stage=?", String.class, id, candidate);
            if (rows.isEmpty() || !validResult(candidate, rows.getFirst())) break;
        }
        for (int i = start; i < STAGES.size(); i++) db.update("DELETE FROM generation_stage_results WHERE job_id=? AND stage=?", id, STAGES.get(i));
        return start;
    }
    private boolean validResult(String stage, String value) {
        try {
            var result = json.readTree(value);
            var data = result.path("data");
            return MODE.equals(result.path("source").asText()) && TEMPLATE.equals(result.path("template").asText()) && !data.isMissingNode() && !data.isNull()
                && switch (stage) {
                    case "ANALYSIS" -> data.path("width").asInt() > 0 && data.path("height").asInt() > 0 && data.path("imageAnalyzed").isBoolean() && !data.path("imageAnalyzed").asBoolean();
                    case "FEATURE_CARD" -> data.path("visualAnchors").isArray() && data.path("fictionalCharacter").isObject();
                    case "PLAN" -> data.isObject() && json.treeToValue(data, Plan.class) != null;
                    case "SCRIPT" -> data.isObject() && json.treeToValue(data, Story.class) != null;
                    case "QUALITY" -> data.path("passed").asBoolean(false) && MockQuality.RULE_VERSION.equals(data.path("ruleVersion").asText());
                    case "VISUALS" -> data.path("backgrounds").isArray() && data.path("characters").isArray() && data.path("events").isArray();
                    default -> false;
                };
        } catch (Exception e) { return false; }
    }

    private JsonNode stageData(String id, String stage) throws JsonProcessingException {
        return json.readTree(db.queryForObject("SELECT result_json FROM generation_stage_results WHERE job_id=? AND stage=?", String.class, id, stage)).path("data");
    }
    private <T> T readStage(String id, String stage, Class<T> type) throws JsonProcessingException {
        return json.treeToValue(stageData(id, stage), type);
    }
    private String envelope(Object data) throws JsonProcessingException {
        return json.writeValueAsString(Map.of("source", MODE, "template", TEMPLATE, "data", data));
    }
    private static Map<String, Object> qualityMarker(Evaluation evaluation) {
        return Map.of("passed", evaluation.passed(), "ruleVersion", MockQuality.RULE_VERSION);
    }
    private void workOnce() {
        try {
            // A connection-scoped database lock prevents overlapping live workers even if a lease expires.
            db.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
                try (var statement = connection.createStatement(); var result = statement.executeQuery("SELECT GET_LOCK(CONCAT(DATABASE(), ':yyy_generation'), 0)")) {
                    if (!result.next() || result.getInt(1) != 1) return null;
                }
                try { claim().ifPresent(this::run); }
                finally { try (var statement = connection.createStatement()) { statement.executeQuery("SELECT RELEASE_LOCK(CONCAT(DATABASE(), ':yyy_generation'))").close(); } }
                return null;
            });
        }
        catch (RuntimeException e) { LOG.warn("Mock generation poll failed: {}", e.getClass().getSimpleName()); }
    }
    private void run(Claim claim) {
        String id = claim.id();
        try {
            for (int index = STAGES.indexOf(claim.stage()); index < STAGES.size(); index++) {
                String stage = STAGES.get(index);
                String next = STAGES.get(Math.min(index + 1, STAGES.size() - 1));
                Thread.sleep(Duration.ofMillis(90));
                Story script = switch (stage) {
                    case "QUALITY", "READY" -> json.treeToValue(stageData(id, "SCRIPT"), Story.class);
                    default -> null;
                };
                Evaluation evaluation = "QUALITY".equals(stage)
                    ? MockQuality.check(readStage(id, "ANALYSIS", Analysis.class), readStage(id, "PLAN", Plan.class), script) : null;
                boolean failed = evaluation != null && !evaluation.passed();
                Object data = switch (stage) {
                    case "ANALYSIS" -> db.queryForObject("""
                        SELECT u.detected_format,u.width,u.height FROM generation_jobs g JOIN uploads u
                          ON u.id=g.upload_id AND u.owner_user_id=g.owner_user_id
                        WHERE g.id=? AND u.storage_state='READY'
                        """, (rs, n) -> new Analysis(rs.getString(1), rs.getInt(2), rs.getInt(3), false), id);
                    case "FEATURE_CARD" -> new FeatureCard(json.treeToValue(stageData(id, "ANALYSIS"), Analysis.class), List.of("示例红灯外壳", "金色提环"), new Character("灯灵", "引路者"));
                    case "PLAN" -> MockQuality.plan(readStage(id, "ANALYSIS", Analysis.class));
                    case "SCRIPT" -> buildStory();
                    case "QUALITY" -> qualityMarker(evaluation);
                    case "VISUALS" -> Map.of("backgrounds", List.of("forest", "moon"), "characters", List.of("lantern"), "events", List.of("starfire"));
                    case "READY" -> Map.of("sceneCount", script.scenes().size());
                    default -> throw new IllegalStateException("Unknown mock stage");
                };
                String result = envelope(data);
                String publication = "READY".equals(stage) ? json.writeValueAsString(script) : null;
                boolean committed = Boolean.TRUE.equals(transaction.execute(ignored -> {
                    // Lock and fence the attempt before any insert. A deleted, cancelled or superseded task cannot publish.
                    if (db.update("UPDATE generation_jobs SET lease_until=TIMESTAMPADD(SECOND,10,CURRENT_TIMESTAMP(6)) WHERE id=? AND execution_token=? AND status='RUNNING' AND current_stage=?", id, claim.token(), stage) != 1) {
                        finish(claim, "CANCELLED", null, "CANCEL_REQUESTED");
                        return false;
                    }
                    db.update("INSERT INTO generation_stage_results (job_id,stage,result_json) VALUES (?,?,?)", id, stage, result);
                    if (publication != null) {
                        if (!Boolean.TRUE.equals(db.queryForObject("SELECT quality_status='PASSED' FROM generation_jobs WHERE id=?", Boolean.class, id)))
                            throw new IllegalStateException("Publication requires a passed quality check");
                        db.update("INSERT INTO generation_stories (job_id,story_json) VALUES (?,?)", id, publication);
                        requireChanged(finish(claim, "SUCCEEDED", null, "RUNNING"));
                    } else if (failed) {
                        insertQualityReports(id, nextReportNumber(id), evaluation, script, currentCorrections(id));
                        db.update("UPDATE generation_jobs SET quality_status='QUALITY_NOT_MET' WHERE id=?", id);
                        requireChanged(finish(claim, "FAILED", "QUALITY_NOT_MET", "RUNNING"));
                    } else {
                        if (evaluation != null) {
                            insertQualityReports(id, nextReportNumber(id), evaluation, script, currentCorrections(id));
                            db.update("UPDATE generation_jobs SET quality_status='PASSED' WHERE id=?", id);
                        }
                        requireChanged(db.update("UPDATE generation_jobs SET current_stage=? WHERE id=? AND execution_token=? AND status='RUNNING'", next, id, claim.token()));
                    }
                    return true;
                }));
                if (!committed || failed) return;
            }
        } catch (InterruptedException e) {
            // Leave the durable lease for restart recovery on shutdown.
            Thread.currentThread().interrupt();
        } catch (JsonProcessingException | RuntimeException e) {
            if (finish(claim, "FAILED", "SIMULATION_FAILED", "RUNNING") == 1) LOG.warn("Mock generation failed: {}", e.getClass().getSimpleName());
            else finish(claim, "CANCELLED", null, "CANCEL_REQUESTED");
        }
    }
    private int finish(Claim claim, String status, String errorCode, String expected) {
        return db.update("UPDATE generation_jobs SET status=?,error_code=?,active_slot=NULL,execution_token=NULL,lease_until=NULL WHERE id=? AND execution_token=? AND status=?", status, errorCode, claim.id(), claim.token(), expected);
    }
    private static void requireChanged(int rows) { if (rows != 1) throw new IllegalStateException("Mock job lost its running state"); }

    private void insertQualityReports(String id, int number, Evaluation evaluation, Story story, int count) {
        var summary = summary(story);
        insertReport(id, number, evaluation.rules().type(), evaluation.rules().passed(), evaluation.rules().issues(), summary, null, count);
        insertReport(id, number + 1, evaluation.semantic().type(), evaluation.semantic().passed(), evaluation.semantic().issues(), summary, null, count);
    }

    private int currentCorrections(String id) { return db.queryForObject("SELECT quality_correction_count FROM generation_jobs WHERE id=?", Integer.class, id); }
    private JsonNode summary(Story story) {
        if (story == null) return null;
        List<Scene> scenes = story.scenes() == null ? List.of() : story.scenes();
        var value = json.createObjectNode().put("titlePresent", story.title() != null && !story.title().isBlank()).put("sceneCount", scenes.size());
        var summary = value.putArray("scenes");
        for (Scene scene : scenes) {
            if (scene == null) summary.addNull();
            else summary.addObject().put("titlePresent", scene.title() != null && !scene.title().isBlank()).put("hasEvent", scene.event() != null);
        }
        return value;
    }

    static Story buildStory() {
        var scenes = List.of(
            scene("01", "雾中来信", "forest", null, "沿着林间石路，一盏无人提着的灯停在一封信上。", "你", "有人托你给我带信？"),
            scene("02", "会说话的门", "forest", null, "信上只有一个地址，门牌却在每次眨眼时改变。", "灯灵", "别盯着门牌，念出信封上的名字。"),
            scene("03", "月影河", "moon", null, "门后是条河。河面照得见月亮，却照不见对岸。", "你", "把灯给我。我们沿着倒影走。"),
            scene("04", "守夜人的誓言", "moon", null, "河中央，信上那个名字浮了起来。是灯灵自己的名字。", "灯灵", "原来，我是在等愿意送我回家的人。"),
            scene("05", "星火回声", "forest", "starfire", "灯灵把灯举过头顶，一点星火照亮了回家的路。", "你", "这次不用我来带路了。"),
            scene("06", "舞台之外", "forest", null, "天亮时，石路旁只剩一封新的信。信封上写着你的名字。", "灯灵", "谢谢。下一个迷路的人，就拜托你了。"));
        return new Story(MODE, TEMPLATE, "灯下未完的故事", new Character("灯灵", "引路者"), scenes);
    }
    private static Scene scene(String id, String title, String bg, String event, String narration, String speaker, String speech) {
        return new Scene(id, title, bg, "lantern", event, List.of(new Line("旁白", narration, "narration"), new Line(speaker, speech, "dialogue")));
    }
    private Story parseStory(String value) { try { return json.readValue(value, Story.class); } catch (JsonProcessingException e) { throw new DataAccessException("Invalid story", e) {}; } }
    static final class InvalidGeneration extends RuntimeException {}
    static final class InvalidQualityCorrection extends RuntimeException {}
    static final class QualityLimit extends RuntimeException {}
    static final class NotFound extends RuntimeException {}
    static final class NotReady extends RuntimeException {}
}
