package local.yyy.accounts;

import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/generation")
final class GenerationController {
    private final GenerationService generations;
    GenerationController(GenerationService generations) { this.generations = generations; }
    record Request(String uploadId, String mode) {}
    record Response(GenerationService.Job job) {}
    record Error(String code, String message) {}

    @PostMapping
    ResponseEntity<?> submit(@AuthenticationPrincipal AccountIdentity identity, @RequestBody Request request) {
        try {
            var result = generations.submit(identity.id(), request.uploadId(), request.mode());
            return ResponseEntity.status(result.created() ? 202 : 200).cacheControl(CacheControl.noStore()).body(new Response(result.job()));
        } catch (GenerationService.InvalidGeneration e) { return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(new Error("INVALID_GENERATION", "当前仅支持显式模拟模式和有效图片。")); }
        catch (GenerationService.NotFound e) { return ResponseEntity.notFound().build(); }
        catch (DataAccessException e) { return unavailable(); }
    }

    @GetMapping
    ResponseEntity<?> list(@AuthenticationPrincipal AccountIdentity identity) {
        try { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(generations.list(identity.id())); }
        catch (DataAccessException e) { return unavailable(); }
    }

    @GetMapping("/{id}/story")
    ResponseEntity<?> story(@AuthenticationPrincipal AccountIdentity identity, @PathVariable String id) {
        if (!GenerationService.validId(id)) return ResponseEntity.notFound().build();
        try { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(generations.story(identity.id(), id)); }
        catch (GenerationService.NotFound e) { return ResponseEntity.notFound().build(); }
        catch (GenerationService.NotReady e) { return ResponseEntity.status(409).cacheControl(CacheControl.noStore()).body(new Error("STORY_NOT_READY", "作品尚不可读，请查看生成进度。")); }
        catch (DataAccessException e) { return unavailable(); }
    }

    @GetMapping("/{id}/assets/{key}")
    ResponseEntity<?> asset(@AuthenticationPrincipal AccountIdentity identity, @PathVariable String id, @PathVariable String key) {
        if (!GenerationService.validId(id)) return ResponseEntity.notFound().build();
        try { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("image/svg+xml")).body(generations.asset(identity.id(), id, key)); }
        catch (GenerationService.NotFound | GenerationService.NotReady e) { return ResponseEntity.notFound().build(); }
        catch (DataAccessException e) { return unavailable(); }
    }

    private static ResponseEntity<Error> unavailable() { return ResponseEntity.status(503).cacheControl(CacheControl.noStore()).body(new Error("GENERATION_UNAVAILABLE", "生成队列暂不可用，请稍后重试。")); }
}
