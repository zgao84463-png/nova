package com.shortdrama.service;

import java.nio.file.Path;
import java.io.*;
import org.springframework.http.ResponseEntity;
import java.util.*;
import software.amazon.awssdk.services.s3.model.*;

/** R2StorageService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface R2StorageService {
    Map<String, Object> settings();

    String newKey(String originalName);

    boolean proxyPlayback();

    ResponseEntity<?> serveImage(String key, String mime);

    ResponseEntity<?> serve(String key, String range, String playlistBase);

    String put(String key, Path file, String contentType);

    void putLogArchive(String key, Path encrypted, String sha256);

    void download(String key, Path destination);

    Map<String, Object> list(String prefix, String token);

    HeadObjectResponse head(String key);

    void delete(String key);

    void deletePrefix(String prefix);

    void configurePlaybackCors();

    String publicUrl(String key);

    void close();
}
