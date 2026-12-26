package com.shortdrama.utils;

import java.nio.file.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import com.shortdrama.service.*;
import com.shortdrama.service.VideoUploadService.*;
import static com.shortdrama.service.VideoUploadService.*;

/** VideoUploadService 使用的无状态校验与值转换，不参与 Spring 注入。 */
public final class VideoUploadValidation {
    private VideoUploadValidation() {}
    public static void conflict(String message) { throw new ResponseStatusException(HttpStatus.CONFLICT, message); }
    public static boolean isVideo(String name) { return name != null && name.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|mov|mkv|webm|avi|m4v)$"); }
    public static String validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) bad("请选择视频");
        if (file.getSize() > 2L * 1024 * 1024 * 1024) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "单个视频不能超过 2GB");
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1); if (!isVideo(name)) bad("支持 MP4、MOV、MKV、WebM、AVI、M4V 视频");
        return AdminCatalogValidation.text(name, 255, "文件名", true);
    }
    public static String contentType(String name) { return name.toLowerCase(Locale.ROOT).endsWith(".mp4") ? "video/mp4" : name.toLowerCase(Locale.ROOT).endsWith(".webm") ? "video/webm" : "application/octet-stream"; }
    public static void bad(String message) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
