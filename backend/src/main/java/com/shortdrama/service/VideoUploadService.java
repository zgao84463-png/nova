package com.shortdrama.service;

import com.shortdrama.entity.TranscodeJobEntity;
import java.nio.file.*;
import java.util.*;
import org.springframework.web.multipart.MultipartFile;

/** VideoUploadService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface VideoUploadService {
    TranscodeJobEntity upload(int dramaId, int number, String title, boolean replace, MultipartFile file, String username);

    Map<String, Object> uploadObject(MultipartFile file);

    Map<String, Object> uploadObjectToKey(MultipartFile file, String key);

    List<TranscodeJobEntity> migrateLocal(String username);

    List<TranscodeJobEntity> enqueue(int dramaId, List<Binding> entries, boolean replace, String username);

    void retry(long id);

    void ensureAssetIdle(String seriesId, String assetId);

    public static class Binding { public String key, title; public int number; }
}
