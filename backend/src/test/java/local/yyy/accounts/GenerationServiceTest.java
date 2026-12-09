package local.yyy.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class GenerationServiceTest {
    @Test void mockStructureRejectsBrokenSceneAndDialogueReferences() {
        var story = GenerationService.buildStory();
        assertThat(GenerationService.validStory(story)).isTrue();
        var scenes = new ArrayList<>(story.scenes());
        var first = scenes.getFirst();
        scenes.set(0, new GenerationService.Scene(first.id(), first.title(), "missing", first.character(), first.event(), first.lines()));
        assertThat(GenerationService.validStory(withScenes(story, scenes))).isFalse();
        scenes.set(0, new GenerationService.Scene(first.id(), first.title(), first.background(), first.character(), null,
            List.of(first.lines().getFirst(), new GenerationService.Line("未知角色", "测试", "dialogue"))));
        assertThat(GenerationService.validStory(withScenes(story, scenes))).isFalse();
        scenes.set(0, scenes.get(1));
        assertThat(GenerationService.validStory(withScenes(story, scenes))).isFalse();
    }

    private GenerationService.Story withScenes(GenerationService.Story story, List<GenerationService.Scene> scenes) {
        return new GenerationService.Story(story.mode(), story.version(), story.title(), story.character(), scenes);
    }
}
