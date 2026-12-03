package com.loopers.domain.storage;

import java.time.Duration;
import java.util.Optional;

/**
 * 원본·생성 이미지 저장소 포트. 운영은 S3, 로컬 개발은 디스크.
 * DB 에는 key 만 저장하고 화면에는 만료되는 URL 로 내려준다.
 */
public interface FileStorage {

    record ObjectInfo(long sizeBytes, String contentType) {
    }

    String presignPut(String key, String contentType, Duration ttl);

    String presignGet(String key, Duration ttl);

    Optional<ObjectInfo> head(String key);

    /** 파일 앞부분 (매직 넘버로 실제 형식 확인) */
    byte[] readPrefix(String key, int length);

    void put(String key, byte[] data, String contentType);

    void delete(String key);

    /** PNG / JPEG 매직 넘버 판별. 아니면 null */
    static String sniffImageType(byte[] head) {
        if (head == null || head.length < 4) {
            return null;
        }
        if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if ((head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') {
            return "image/png";
        }
        return null;
    }
}
