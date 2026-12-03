package com.loopers.interfaces.api.storage;

import com.loopers.domain.storage.FileStorage;
import com.loopers.infrastructure.storage.LocalFileStorage;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * STORAGE_TYPE=local 및 개발/테스트 프로필에서만 켜진다.
 * 운영(prd) 프로필에서는 이 무서명 로컬 저장소 API를 노출하지 않는다.
 * 운영 사진 업로드는 S3 + presigned URL 을 사용한다.
 * 크기·형식 검증은 업로드 완료 확인(203)에서 한다.
 */
@Hidden
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/local-storage")
@ConditionalOnProperty(prefix = "zaone.storage", name = "type", havingValue = "local")
@Profile({"local", "local-dev", "test"})
public class LocalStorageController {

    private static final int MAX_BYTES = 10 * 1024 * 1024 + 1;

    private final FileStorage fileStorage;

    @PutMapping("/{folder}/{file}")
    public ResponseEntity<Void> put(@PathVariable("folder") String folder, @PathVariable("file") String file,
                                    HttpServletRequest request) throws IOException {
        byte[] data = request.getInputStream().readNBytes(MAX_BYTES);
        if (data.length >= MAX_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        }
        fileStorage.put(folder + "/" + file, data, request.getContentType());
        return ResponseEntity.ok().build();
    }

    @GetMapping("/{folder}/{file}")
    public ResponseEntity<byte[]> get(@PathVariable("folder") String folder, @PathVariable("file") String file)
        throws IOException {
        Path path = ((LocalFileStorage) fileStorage).resolve(folder + "/" + file);
        if (!Files.exists(path)) {
            return ResponseEntity.notFound().build();
        }
        String type = Files.probeContentType(path);
        return ResponseEntity.ok()
            .contentType(type != null ? MediaType.parseMediaType(type) : MediaType.APPLICATION_OCTET_STREAM)
            .body(Files.readAllBytes(path));
    }
}
