package com.shortdrama.utils;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.shortdrama.service.*;
import com.shortdrama.service.AdminCatalogService.*;
import static com.shortdrama.service.AdminCatalogService.*;

/** AdminCatalogService 使用的无状态校验与值转换，不参与 Spring 注入。 */
public final class AdminCatalogValidation {
    private AdminCatalogValidation() {}
    public static String text(String value, int limit, String field, boolean required) {
        String result = value == null ? "" : value.trim();
        if (required && result.isEmpty()) bad(field + "不能为空");
        if (result.length() > limit) bad(field + "不能超过 " + limit + " 字");
        return result;
    }
    public static boolean validUrl(String value) { return value.startsWith("/") && !value.startsWith("//") || value.matches("(?i)^https?://[^\\s]+$"); }
    public static void bad(String message) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    public static long counter(Long value, String field) {
        long count = value == null ? 0 : value;
        if (count < 0 || count > 1000000000000L) bad(field + "应为 0～1000000000000 的整数");
        return count;
    }
}
