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
    private final GenerationDeletion deletions;
    GenerationController(GenerationService generations, GenerationDeletion deletions) { this.generations = generations; this.deletions = deletions; }
    record Request(String uploadId, String mode) {}
    record Response(GenerationService.Job job) {}
    record Error(String code, String message) {}
    record Retry(int attemptNumber) {}
    record Correction(int checkNumber, java.util.List<String> issueCodes) {}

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

    @PostMapping("/{id}/regenerate")
    ResponseEntity<?> regenerate(@AuthenticationPrincipal AccountIdentity identity, @PathVariable String id) {
        return action(id, () -> {
            var result = generations.regenerate(identity.id(), id);
            return ResponseEntity.status(result.created() ? 202 : 200).cacheControl(CacheControl.noStore()).body(new Response(result.job()));
        });
    }

    @PostMapping("/{id}/retry")
    ResponseEntity<?> retry(@AuthenticationPrincipal AccountIdentity identity, @PathVariable String id, @RequestBody Retry retry) {
        return action(id, () -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Response(generations.retry(identity.id(), id, retry.attemptNumber()))));
    }

    @PostMapping("/{id}/cancel")
    ResponseEntity<?> cancel(@AuthenticationPrincipal AccountIdentity identity, @PathVariable String id) {
        return action(id, () -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Response(generations.cancel(identity.id(), id))));
    }

    @GetMapping("/{id}/quality")
    ResponseEntity<?> quality(@AuthenticationPrincipal AccountIdentity identity, @PathVariable String id) {
        if (!GenerationService.validId(id)) return ResponseEntity.notFound().build();
        try { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(generations.quality(identity.id(), id)); }
        catch (GenerationService.NotFound e) { return ResponseEntity.notFound().build(); }
        catch (DataAccessException e) { return unavailable(); }
    }

    @PostMapping("/{id}/quality-corrections")
    ResponseEntity<?> correct(@AuthenticationPrincipal AccountIdentity identity, @PathVariable String id, @RequestBody Correction correction) {
        return action(id, () -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Response(generations.correct(identity.id(), id, correction.checkNumber(), correction.issueCodes()))));
    }

    @GetMapping("/deletions")
    ResponseEntity<?> deletions(@AuthenticationPrincipal AccountIdentity identity) {
        try { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(deletions.list(identity.id())); }
        catch (DataAccessException e) { return unavailable(); }
    }

    @DeleteMapping("/works/{uploadId}")
    ResponseEntity<?> delete(@AuthenticationPrincipal AccountIdentity identity, @PathVariable String uploadId) {
        return action(uploadId, () -> deletions.delete(identity.id(), uploadId)
            ? ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
            : ResponseEntity.status(503).cacheControl(CacheControl.noStore()).body(new Error("CLEANUP_REQUIRED", "作品已不可访问，但原图清理尚未完成。请重试清理。")));
    }

    private ResponseEntity<?> action(String id, java.util.function.Supplier<ResponseEntity<?>> work) {
        if (!GenerationService.validId(id)) return ResponseEntity.notFound().build();
        try { return work.get(); }
        catch (GenerationService.NotFound e) { return ResponseEntity.notFound().build(); }
        catch (GenerationService.NotReady e) { return ResponseEntity.status(409).cacheControl(CacheControl.noStore()).body(new Error("INVALID_STATE", "当前状态不允许此操作，请刷新后重试。")); }
        catch (GenerationService.InvalidGeneration e) { return ResponseEntity.badRequest().body(new Error("INVALID_GENERATION", "无效的生成操作。")); }
        catch (GenerationService.InvalidQualityCorrection e) { return ResponseEntity.badRequest().body(new Error("INVALID_QUALITY_CORRECTION", "只能选择最近质量报告指出的可修正问题。")); }
        catch (GenerationService.QualityLimit e) { return ResponseEntity.status(409).cacheControl(CacheControl.noStore()).body(new Error("QUALITY_NOT_MET", "质量修正次数已达上限，作品不会发布。")); }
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
