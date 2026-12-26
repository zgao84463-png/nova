package com.shortdrama.service;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.multipart.MultipartFile;

/** ImageAssetService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface ImageAssetService {
    Map<String, Object> list(String query, int page);

    Map<String, Object> upload(MultipartFile file);

    ResponseEntity<?> read(String id);

    void delete(String id);
}
