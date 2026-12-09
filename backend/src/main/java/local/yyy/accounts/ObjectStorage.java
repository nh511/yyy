package local.yyy.accounts;

import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import okhttp3.OkHttpClient;
import java.time.Duration;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

interface ObjectStorage {
    void put(String key, Path file, String contentType, long size) throws Exception;
    InputStream get(String key) throws Exception;
    void remove(String key) throws Exception;
}

@Configuration
class StorageConfiguration {
    @Bean ObjectStorage objectStorage(StorageProperties properties) {
        if (properties.accessKey() == null || properties.accessKey().isBlank()
                || properties.secretKey() == null || properties.secretKey().isBlank()) return new UnavailableObjectStorage();
        return new MinioObjectStorage(properties);
    }
}

final class UnavailableObjectStorage implements ObjectStorage {
    private static IllegalStateException unavailable() { return new IllegalStateException("MinIO credentials are required for T002."); }
    @Override public void put(String key, Path file, String contentType, long size) { throw unavailable(); }
    @Override public InputStream get(String key) { throw unavailable(); }
    @Override public void remove(String key) { throw unavailable(); }
}

final class MinioObjectStorage implements ObjectStorage {
    private final MinioClient client;
    private final String bucket;

    MinioObjectStorage(StorageProperties properties) {
        if (properties.accessKey() == null || properties.accessKey().isBlank()
                || properties.secretKey() == null || properties.secretKey().isBlank()) {
            throw new IllegalStateException("MinIO credentials are required for T002.");
        }
        this.client = MinioClient.builder().endpoint(properties.endpoint())
            .credentials(properties.accessKey(), properties.secretKey()).region("us-east-1")
            .httpClient(new OkHttpClient.Builder().callTimeout(Duration.ofSeconds(8))
                .connectTimeout(Duration.ofSeconds(2)).retryOnConnectionFailure(false).build()).build();
        this.bucket = properties.bucket();
    }

    @Override public void put(String key, Path file, String contentType, long size) throws Exception {
        try (InputStream input = Files.newInputStream(file)) {
            client.putObject(PutObjectArgs.builder().bucket(bucket).object(key).stream(input, size, -1)
                .contentType(contentType).build());
        }
    }

    @Override public InputStream get(String key) throws Exception {
        return client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build());
    }

    @Override public void remove(String key) throws Exception {
        client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
    }
}
