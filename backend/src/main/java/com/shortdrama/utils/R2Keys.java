package com.shortdrama.utils;

import java.io.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.s3.model.*;
import com.shortdrama.service.*;
import com.shortdrama.service.R2StorageService.*;
import static com.shortdrama.service.R2StorageService.*;

/** R2StorageService 使用的无状态校验与值转换，不参与 Spring 注入。 */
public final class R2Keys {
    private R2Keys() {}
    public static void validateKey(String key) {
        if (key == null || key.isEmpty() || key.length() > 1024 || key.startsWith("/") || key.contains("\\")
                || key.matches("(?s).*\\p{Cntrl}.*") || Arrays.asList(key.split("/", -1)).contains("..")) bad("对象键无效");
    }
    public static void bad(String message) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
