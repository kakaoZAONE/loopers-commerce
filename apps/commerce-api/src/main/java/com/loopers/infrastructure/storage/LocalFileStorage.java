package com.loopers.infrastructure.storage;

import com.loopers.domain.storage.FileStorage;
import com.loopers.support.config.ZaoneProperties;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

/**
 * 로컬 개발용 디스크 저장소. 업로드·조회 URL = {publicBaseUrl}/api/v1/local-storage/{key}
 * AWS 없이 FE 업로드 흐름을 테스트할 수 있다. 운영에서는 쓰지 않는다.
 */
public class LocalFileStorage implements FileStorage {

    private final Path root;
    private final String baseUrl;

    public LocalFileStorage(ZaoneProperties properties) {
        this.root = Path.of(properties.storage().localDir()).toAbsolutePath().normalize();
        this.baseUrl = properties.publicBaseUrl().replaceAll("/$", "") + "/api/v1/local-storage/";
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path resolve(String key) {
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("invalid key");
        }
        return path;
    }

    @Override
    public String presignPut(String key, String contentType, Duration ttl) {
        return baseUrl + key;
    }

    @Override
    public String presignGet(String key, Duration ttl) {
        return baseUrl + key;
    }

    @Override
    public Optional<ObjectInfo> head(String key) {
        Path path = resolve(key);
        if (!Files.exists(path)) {
            return Optional.empty();
        }
        try {
            return Optional.of(new ObjectInfo(Files.size(path), Files.probeContentType(path)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public byte[] readPrefix(String key, int length) {
        try (InputStream in = Files.newInputStream(resolve(key))) {
            return in.readNBytes(length);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void put(String key, byte[] data, String contentType) {
        try {
            Path path = resolve(key);
            Files.createDirectories(path.getParent());
            Files.write(path, data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
