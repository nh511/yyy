package local.yyy.accounts;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import local.yyy.accounts.GenerationService.Analysis;
import local.yyy.accounts.GenerationService.Scene;
import local.yyy.accounts.GenerationService.Story;

final class MockQuality {
    static final String RULE_VERSION = "rules-v1";
    static final String SCENE_VERSION = "scene-v1";
    static final String PROMPT_VERSION = "mock-plan-v1";
    static final int MAX_CORRECTIONS = 2;
    private static final Set<String> HOLDERS = Set.of("floor", "guide", "reader");

    // All descendants inherit their section's origin; plan scenes and the entire story are FICTION.
    record Anchor(String id, String origin, String source, String description) {}
    record Beat(String sceneId, String anchorId, String lanternBefore, String lanternAfter) {}
    record Plan(List<Anchor> anchors, List<Beat> scenes) {}
    record Issue(String code, String path, String message, boolean correctable) {}
    record Check(String type, boolean passed, List<Issue> issues) {}
    record Evaluation(Check rules, Check semantic) {
        boolean passed() { return rules.passed() && semantic.passed(); }
        List<Issue> issues() { return java.util.stream.Stream.concat(rules.issues().stream(), semantic.issues().stream()).toList(); }
    }

    static Plan plan(Analysis facts) {
        return new Plan(List.of(new Anchor("metadata", "FACT", "upload.metadata", facts.format() + " " + facts.width() + "x" + facts.height()),
            new Anchor("subject", "UNCERTAINTY", "image.not_analyzed", "原图主体未知"),
            new Anchor("guide", "FICTION", "lantern-v1", "示例灯灵")), List.of(
            new Beat("01", "guide", "floor", "guide"), new Beat("02", "guide", "guide", "guide"),
            new Beat("03", "guide", "guide", "reader"), new Beat("04", "guide", "reader", "reader"),
            new Beat("05", "guide", "reader", "guide"), new Beat("06", "guide", "guide", "guide")));
    }

    static Evaluation check(Analysis facts, Plan plan, Story story) {
        var rules = new ArrayList<Issue>();
        var semantic = new ArrayList<Issue>();
        if (plan == null || !plan(facts).anchors().equals(plan.anchors()))
            rules.add(new Issue("SOURCE_MISMATCH", "/plan/anchors", "事实、不确定性或创作来源标记不匹配", false));
        var beats = plan == null ? null : plan.scenes();
        var scenes = story == null ? null : story.scenes();
        if (story == null || !GenerationService.MODE.equals(story.mode()) || !GenerationService.TEMPLATE.equals(story.version()))
            rules.add(new Issue("INVALID_VERSION", "/story", "剧本模式或版本不匹配", false));
        if (story != null && blank(story.title())) rules.add(new Issue("MISSING_TITLE", "/story/title", "缺少作品标题", true));
        String name = story == null || story.character() == null ? null : story.character().name();
        if (blank(name) || blank(story.character().role())) rules.add(new Issue("MISSING_CHARACTER", "/story/character", "角色字段不完整", false));
        if (scenes == null || scenes.size() < 6 || scenes.size() > 8 || beats == null || beats.size() != scenes.size()) {
            rules.add(new Issue("SCENE_COUNT", "/story/scenes", "规划和剧本必须对应 6 至 8 个场景", false));
        } else {
            Set<String> ids = new HashSet<>();
            String previous = "floor";
            boolean event = false;
            for (int i = 0; i < scenes.size(); i++) {
                Scene scene = scenes.get(i);
                Beat beat = beats.get(i);
                String p = "/story/scenes/" + i, b = "/plan/scenes/" + i;
                if (scene == null) { rules.add(new Issue("MISSING_SCENE", p, "缺少场景", false)); continue; }
                if (blank(scene.id()) || !ids.add(scene.id()) || beat == null || !scene.id().equals(beat.sceneId()))
                    rules.add(new Issue("INVALID_SCENE_REFERENCE", p + "/id", "场景 ID 缺失、重复或与规划不一致", false));
                if (beat == null || !"guide".equals(beat.anchorId())) rules.add(new Issue("INVALID_ANCHOR_REFERENCE", b + "/anchorId", "场景未引用有效的创作锚点", false));
                if (beat == null || !holder(beat.lanternBefore()) || !holder(beat.lanternAfter())) {
                    rules.add(new Issue("INVALID_ITEM_STATE", b, "灯的前后持有状态不完整或无效", false));
                    previous = null;
                } else {
                    if (previous != null && !previous.equals(beat.lanternBefore()))
                        rules.add(new Issue("ITEM_STATE_CONTRADICTION", b + "/lanternBefore", "灯的持有状态与上一场结尾不一致", false));
                    previous = beat.lanternAfter();
                }
                if (blank(scene.title())) rules.add(new Issue("MISSING_SCENE_TITLE", p + "/title", "缺少场景标题", true));
                if (!"forest".equals(scene.background()) && !"moon".equals(scene.background())) rules.add(new Issue("INVALID_BACKGROUND_REFERENCE", p + "/background", "背景引用无效", false));
                if (!"lantern".equals(scene.character())) rules.add(new Issue("INVALID_CHARACTER_REFERENCE", p + "/character", "立绘引用无效", false));
                if (scene.event() != null && !"starfire".equals(scene.event())) rules.add(new Issue("INVALID_EVENT_REFERENCE", p + "/event", "事件图引用无效", false));
                event |= "starfire".equals(scene.event());
                if (scene.lines() == null || scene.lines().size() < 2) rules.add(new Issue("MISSING_LINES", p + "/lines", "旁白或对白不足", false));
                if (scene.lines() != null) for (int j = 0; j < scene.lines().size(); j++) {
                    var line = scene.lines().get(j);
                    String l = p + "/lines/" + j;
                    if (line == null || blank(line.text())) rules.add(new Issue("MISSING_LINE_TEXT", l, "行文本缺失", false));
                    else if (!("narration".equals(line.kind()) && "旁白".equals(line.speaker())) &&
                        !("dialogue".equals(line.kind()) && ("你".equals(line.speaker()) || (name != null && name.equals(line.speaker())))))
                        rules.add(new Issue("INVALID_SPEAKER_REFERENCE", l, "行类型或说话者引用无效", false));
                    if (line != null && line.text() != null && line.text().contains("已确认事实"))
                        semantic.add(new Issue("FICTION_AS_FACT", l + "/text", "固定 MOCK 反例：把虚构对白声明为事实", false));
                }
            }
            // Fixed fixture: the fifth scene is the template's key event, not a learned judgment.
            if (!event && scenes.get(4) != null && scenes.get(4).event() == null)
                semantic.add(new Issue("MISSING_EVENT_BEAT", "/story/scenes/4/event", "固定 MOCK 检查：缺少星火事件", true));
        }
        return new Evaluation(new Check("RULE_CHECK", rules.isEmpty(), List.copyOf(rules)),
            new Check("MOCK_SEMANTIC_CHECK", semantic.isEmpty(), List.copyOf(semantic)));
    }

    static Story correct(Story story, List<Issue> issues) {
        String title = story.title();
        List<Scene> scenes = story.scenes() == null ? null : new ArrayList<>(story.scenes());
        for (var issue : issues) {
            switch (issue.code()) {
                case "MISSING_TITLE" -> title = "灯下未完的故事";
                case "MISSING_SCENE_TITLE" -> {
                    int index = Integer.parseInt(issue.path().split("/")[3]);
                    var scene = scenes.get(index);
                    scenes.set(index, new Scene(scene.id(), "未命名场景", scene.background(), scene.character(), scene.event(), scene.lines()));
                }
                case "MISSING_EVENT_BEAT" -> {
                    var scene = scenes.get(4);
                    scenes.set(4, new Scene(scene.id(), scene.title(), scene.background(), scene.character(), "starfire", scene.lines()));
                }
                default -> throw new IllegalArgumentException("Issue cannot be corrected");
            }
        }
        return new Story(story.mode(), story.version(), title, story.character(), scenes);
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static boolean holder(String value) { return value != null && HOLDERS.contains(value); }
    private MockQuality() {}
}
