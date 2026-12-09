package local.yyy.accounts;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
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
    }
    record Job(String id, String uploadId, String mode, String status, String stage, int completedStages, String errorCode) {}
    record Submission(Job job, boolean created) {}
    record Analysis(String format, int width, int height, boolean imageAnalyzed) {}
    record FeatureCard(Analysis observedMetadata, List<String> visualAnchors, Character fictionalCharacter) {}
    record Story(String mode, String version, String title, Character character, List<Scene> scenes) {}
    record Character(String name, String role) {}
    record Scene(String id, String title, String background, String character, String event, List<Line> lines) {}
    record Line(String speaker, String text, String kind) {}

    @PostConstruct void start() { worker.scheduleWithFixedDelay(this::workOnce, 0, 120, TimeUnit.MILLISECONDS); }
    @PreDestroy void stop() { worker.shutdownNow(); }

    Submission submit(long ownerId, String uploadId, String mode) {
        if (!MODE.equals(mode) || !validId(uploadId)) throw new InvalidGeneration();
        String id = UUID.randomUUID().toString();
        try {
            int inserted = db.update("""
                INSERT INTO generation_jobs (id,owner_user_id,upload_id,mode,template_version,status,current_stage)
                SELECT ?,owner_user_id,id,?,?,'QUEUED','ANALYSIS' FROM uploads
                WHERE id=? AND owner_user_id=? AND storage_state='READY'
                """, id, MODE, TEMPLATE, uploadId, ownerId);
            if (inserted == 0) throw new NotFound();
            return new Submission(find(ownerId, id), true);
        } catch (DuplicateKeyException e) {
            var existing = db.query("SELECT id FROM generation_jobs WHERE owner_user_id=? AND upload_id=? AND mode=? AND template_version=?",
                (rs, n) -> rs.getString(1), ownerId, uploadId, MODE, TEMPLATE).stream().findFirst();
            if (existing.isEmpty()) throw e;
            return new Submission(find(ownerId, existing.get()), false);
        }
    }

    static boolean validId(String id) { return id != null && id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}"); }

    List<Job> list(long ownerId) {
        return db.query("SELECT id,upload_id,mode,status,current_stage,error_code,(SELECT COUNT(*) FROM generation_stage_results r WHERE r.job_id=g.id) FROM generation_jobs g WHERE owner_user_id=? ORDER BY created_at DESC", (rs, n) -> new Job(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(7), rs.getString(6)), ownerId);
    }
    Job find(long ownerId, String id) {
        return db.query("SELECT id,upload_id,mode,status,current_stage,error_code,(SELECT COUNT(*) FROM generation_stage_results r WHERE r.job_id=g.id) FROM generation_jobs g WHERE id=? AND owner_user_id=?", (rs, n) -> new Job(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(7), rs.getString(6)), id, ownerId).stream().findFirst().orElse(null);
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
    private Optional<String> claim() {
        if (db.queryForObject("SELECT COUNT(*) FROM generation_jobs WHERE active_slot='ACTIVE'", Integer.class) > 0) return Optional.empty();
        var next = db.query("SELECT id FROM generation_jobs WHERE status='QUEUED' ORDER BY created_at,id LIMIT 1", (rs, n) -> rs.getString(1)).stream().findFirst();
        if (next.isEmpty()) return Optional.empty();
        try {
            return db.update("UPDATE generation_jobs SET status='RUNNING',active_slot='ACTIVE',current_stage='ANALYSIS' WHERE id=? AND status='QUEUED'", next.get()) == 1 ? next : Optional.empty();
        } catch (DuplicateKeyException e) { return Optional.empty(); }
    }
    private void workOnce() {
        try { claim().ifPresent(this::run); }
        catch (RuntimeException e) { LOG.warn("Mock generation poll failed: {}", e.getClass().getSimpleName()); }
    }
    private void run(String id) {
        try {
            Story story = buildStory();
            Analysis analysis = db.queryForObject("""
                SELECT u.detected_format,u.width,u.height FROM generation_jobs g JOIN uploads u
                  ON u.id=g.upload_id AND u.owner_user_id=g.owner_user_id
                WHERE g.id=? AND u.storage_state='READY'
                """, (rs, n) -> new Analysis(rs.getString(1), rs.getInt(2), rs.getInt(3), false), id);
            for (int index = 0; index < STAGES.size(); index++) {
                String stage = STAGES.get(index);
                String next = STAGES.get(Math.min(index + 1, STAGES.size() - 1));
                Thread.sleep(Duration.ofMillis(90));
                Object data = switch (stage) {
                    case "ANALYSIS" -> analysis;
                    case "FEATURE_CARD" -> new FeatureCard(analysis, List.of("示例红灯外壳", "金色提环"), story.character());
                    case "PLAN" -> story.scenes().stream().map(s -> Map.of("id", s.id(), "title", s.title())).toList();
                    case "SCRIPT" -> story;
                    case "QUALITY" -> Map.of("passed", validStory(story), "check", "MOCK_STRUCTURE");
                    case "VISUALS" -> Map.of("backgrounds", List.of("forest", "moon"), "characters", List.of("lantern"), "events", List.of("starfire"));
                    case "READY" -> Map.of("sceneCount", story.scenes().size());
                    default -> throw new IllegalStateException("Unknown mock stage");
                };
                boolean failed = "QUALITY".equals(stage) && !validStory(story);
                String result = json.writeValueAsString(Map.of("source", MODE, "template", TEMPLATE, "data", data));
                String publication = "READY".equals(stage) ? json.writeValueAsString(story) : null;
                transaction.executeWithoutResult(ignored -> {
                    db.update("INSERT INTO generation_stage_results (job_id,stage,result_json) VALUES (?,?,?)", id, stage, result);
                    if (publication != null) {
                        db.update("INSERT INTO generation_stories (job_id,story_json) VALUES (?,?)", id, publication);
                        finish(id, "SUCCEEDED", null);
                    } else if (failed) {
                        finish(id, "FAILED", "MOCK_CONTRACT_FAILED");
                    } else {
                        requireChanged(db.update("UPDATE generation_jobs SET current_stage=? WHERE id=? AND status='RUNNING'", next, id));
                    }
                });
                if (failed) return;
            }
        } catch (InterruptedException e) {
            finish(id, "FAILED", "SIMULATION_FAILED");
            Thread.currentThread().interrupt();
        } catch (JsonProcessingException | RuntimeException e) {
            LOG.warn("Mock generation failed: job={}, errorType={}", id, e.getClass().getSimpleName());
            finish(id, "FAILED", "SIMULATION_FAILED");
        }
    }
    private void finish(String id, String status, String errorCode) {
        requireChanged(db.update("UPDATE generation_jobs SET status=?,error_code=?,active_slot=NULL WHERE id=? AND status='RUNNING'", status, errorCode, id));
    }
    private static void requireChanged(int rows) { if (rows != 1) throw new IllegalStateException("Mock job lost its running state"); }

    static boolean validStory(Story story) {
        if (!MODE.equals(story.mode()) || !TEMPLATE.equals(story.version()) || story.title().isBlank()
                || story.scenes().size() < 6 || story.scenes().size() > 8) return false;
        var ids = new HashSet<String>();
        return story.scenes().stream().allMatch(s -> !s.id().isBlank() && ids.add(s.id()) && !s.title().isBlank()
            && List.of("forest", "moon").contains(s.background()) && "lantern".equals(s.character())
            && (s.event() == null || "starfire".equals(s.event())) && s.lines().size() >= 2
            && s.lines().stream().allMatch(line -> !line.text().isBlank() && switch (line.kind()) {
                case "narration" -> "旁白".equals(line.speaker());
                case "dialogue" -> List.of("你", story.character().name()).contains(line.speaker());
                default -> false;
            }));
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
    static final class NotFound extends RuntimeException {}
    static final class NotReady extends RuntimeException {}
}
