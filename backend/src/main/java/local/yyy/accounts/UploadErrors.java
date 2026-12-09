package local.yyy.accounts;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
final class UploadErrors {
    record ApiError(String code, String message) {}

    @ExceptionHandler({MaxUploadSizeExceededException.class, MultipartException.class, MissingServletRequestPartException.class})
    ResponseEntity<ApiError> invalidMultipart(Exception ignored) {
        return ResponseEntity.badRequest().body(new ApiError("INVALID_IMAGE", "图片大小或上传内容不符合要求。"));
    }
}
