package com.shortdrama.service;

import java.util.*;
import org.springframework.web.multipart.MultipartFile;

/** SeriesStorageService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface SeriesStorageService {
    Map<String, Object> list(String query, int page);

    Map<String, Object> list(String query, int page, int size, String filter);

    Map<String, Object> detail(String id);

    Map<String, Object> create(SeriesDraft draft);

    Map<String, Object> update(String id, SeriesDraft draft);

    void delete(String id);

    Map<String, Object> upload(String seriesId, String assetId, int number, String title, MultipartFile file, boolean compact);

    Map<String, Object> upload(String seriesId, String assetId, int number, String title, MultipartFile file, boolean compact, String username);

    Map<String, Object> bind(String id, BindRequest request, String username);

    void deleteAsset(String id, String assetId);

    public static class SeriesDraft { public String title, image, description; }

    public static class BindRequest { public Integer dramaId; public String title, en, genre, image; public boolean replace; public List<String> tags = new ArrayList<>(); public List<Entry> entries; }

    public static class Entry { public String assetId, title; public int number; }
}
