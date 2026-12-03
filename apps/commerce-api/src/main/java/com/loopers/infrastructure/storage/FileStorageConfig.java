package com.loopers.infrastructure.storage;

import com.loopers.domain.storage.FileStorage;
import com.loopers.support.config.ZaoneProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FileStorageConfig {

    @Bean
    public FileStorage fileStorage(ZaoneProperties properties) {
        if (properties.storage().isLocal()) {
            return new LocalFileStorage(properties);
        }
        if (properties.storage().s3Bucket() == null || properties.storage().s3Bucket().isBlank()) {
            throw new IllegalStateException("STORAGE_TYPE=s3 이면 S3_BUCKET 환경 변수가 필요합니다.");
        }
        return new S3FileStorage(properties.storage());
    }
}
