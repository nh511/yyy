package local.yyy.accounts;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "yyy.storage")
record StorageProperties(String endpoint, String accessKey, String secretKey, String bucket) {}
