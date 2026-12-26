package com.shortdrama.utils;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.shortdrama.service.*;
import com.shortdrama.service.SeriesStorageService.*;
import static com.shortdrama.service.SeriesStorageService.*;

/** SeriesStorageService 使用的无状态校验与值转换，不参与 Spring 注入。 */
public final class SeriesStoragePaths {
    private SeriesStoragePaths() {}
    public static void validateDraft(SeriesDraft draft) {
        if (draft == null) bad("请输入短剧资料");
        draft.title = AdminCatalogValidation.text(draft.title, 120, "短剧名称", true);
        draft.description = AdminCatalogValidation.text(draft.description, 10000, "简介", false);
        draft.image = AdminCatalogValidation.text(draft.image, 2048, "海报地址", false);
        if (!draft.image.isEmpty() && !(draft.image.startsWith("/") && !draft.image.startsWith("//") || draft.image.matches("(?i)^https?://[^\\s]+$"))) bad("海报地址必须为站内路径或 HTTP/HTTPS 地址");
    }
    public static String prefix(String id) { validateId(id); return "nova/series/" + id + "/"; }
    public static void validateId(String id) { if (id == null || !id.matches("[a-f0-9]{32}")) bad("短剧或素材标识无效"); }
    public static void bad(String text) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, text); }
    public static void conflict(String text) { throw new ResponseStatusException(HttpStatus.CONFLICT, text); }
}
