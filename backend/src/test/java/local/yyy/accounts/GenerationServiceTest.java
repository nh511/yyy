package local.yyy.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class GenerationServiceTest {
    private final GenerationService.Analysis facts = new GenerationService.Analysis("PNG", 1, 1, false);
    private final MockQuality.Plan plan = MockQuality.plan(facts);
    private final GenerationService.Story story = GenerationService.buildStory();

    @Test void fixedMockPassAndDirectedCorrection() {
        assertThat(MockQuality.check(facts, plan, story).passed()).isTrue();
        var scenes = new ArrayList<>(story.scenes());
        var s = scenes.get(4);
        scenes.set(4, new GenerationService.Scene(s.id(), s.title(), s.background(), s.character(), null, s.lines()));
        var draft = withScenes(scenes);
        var fail = MockQuality.check(facts, plan, draft);
        assertThat(fail.rules().type()).isEqualTo("RULE_CHECK");
        assertThat(fail.rules().passed()).isTrue();
        assertThat(fail.semantic().type()).isEqualTo("MOCK_SEMANTIC_CHECK");
        assertThat(fail.semantic().passed()).isFalse();
        assertThat(fail.semantic().issues()).extracting(MockQuality.Issue::code).containsExactly("MISSING_EVENT_BEAT");
        assertThat(MockQuality.correct(draft, fail.semantic().issues())).isEqualTo(story);
    }

    @Test void rulesRejectMissingFieldsAndBrokenReferences() {
        var scenes = new ArrayList<>(story.scenes());
        scenes.set(0, new GenerationService.Scene("", "", "missing", "lantern", null,
            List.of(new GenerationService.Line("未知角色", "已确认事实", "dialogue"))));
        var fail = MockQuality.check(facts, plan, withScenes(scenes));
        assertThat(fail.rules().issues()).extracting(MockQuality.Issue::code)
            .contains("INVALID_SCENE_REFERENCE", "MISSING_SCENE_TITLE", "INVALID_BACKGROUND_REFERENCE", "INVALID_SPEAKER_REFERENCE");
        assertThat(fail.semantic().issues()).extracting(MockQuality.Issue::code).containsExactly("FICTION_AS_FACT");
        scenes.set(0, scenes.get(1));
        assertThat(MockQuality.check(facts, plan, withScenes(scenes)).passed()).isFalse();
    }

    @Test void rejectsContradictoryItemStateAndRelabelledUncertainty() {
        var beats = new ArrayList<>(plan.scenes());
        beats.set(1, new MockQuality.Beat("02", "guide", "floor", "guide"));
        var anchors = new ArrayList<>(plan.anchors());
        var unknown = anchors.get(1);
        anchors.set(1, new MockQuality.Anchor(unknown.id(), "FACT", unknown.source(), unknown.description()));
        var result = MockQuality.check(facts, new MockQuality.Plan(anchors, beats), story);
        assertThat(result.rules().issues()).extracting(MockQuality.Issue::code)
            .containsExactly("SOURCE_MISMATCH", "ITEM_STATE_CONTRADICTION");
        assertThat(result.rules().issues()).noneMatch(MockQuality.Issue::correctable);
    }

    private GenerationService.Story withScenes(List<GenerationService.Scene> scenes) {
        return new GenerationService.Story(story.mode(), story.version(), story.title(), story.character(), scenes);
    }
}
