package local.yyy.accounts;

import java.io.InputStream;
import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/uploads")
final class UploadsController {
    private final UploadService uploads;
    UploadsController(UploadService uploads) { this.uploads = uploads; }

    record UploadResponse(UploadService.Upload upload) {}
    record ApiError(String code, String message) {}

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<?> upload(@AuthenticationPrincipal AccountIdentity identity, @RequestPart("file") MultipartFile file,
            HttpServletRequest request) throws java.io.IOException, jakarta.servlet.ServletException {
        try {
            if (request.getParts().size() != 1) throw new UploadService.InvalidImage("每次只能上传一张图片。");
            return ResponseEntity.status(201).body(new UploadResponse(uploads.save(identity.id(), file)));
        } catch (UploadService.InvalidImage e) {
            return ResponseEntity.badRequest().body(new ApiError("INVALID_IMAGE", e.getMessage()));
        } catch (UploadService.StorageFailure e) {
            return unavailable();
        }
    }

    @GetMapping
    ResponseEntity<?> list(@AuthenticationPrincipal AccountIdentity identity) {
        try { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(uploads.list(identity.id())); }
        catch (DataAccessException e) { return unavailable(); }
    }

    @GetMapping("/{id}/content")
    ResponseEntity<?> content(@AuthenticationPrincipal AccountIdentity identity, @PathVariable String id) {
        if (!id.matches("[0-9a-fA-F-]{36}")) return ResponseEntity.notFound().build();
        try {
            var row = uploads.findReady(identity.id(), id);
            if (row == null) return ResponseEntity.notFound().build();
            InputStream stream = uploads.read(row);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(row.contentType()))
                .contentLength(row.sizeBytes()).header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename*=UTF-8''" + encode(row.filename()))
                .body(new InputStreamResource(stream));
        } catch (Exception e) {
            return unavailable();
        }
    }

    private static ResponseEntity<ApiError> unavailable() {
        return ResponseEntity.status(503).cacheControl(CacheControl.noStore())
            .body(new ApiError("STORAGE_UNAVAILABLE", "图片存储暂不可用，请稍后重试。"));
    }

    private static String encode(String filename) { return java.net.URLEncoder.encode(filename, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20"); }
}
