package com.shortdrama.service;

import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.annotation.*;

/** SystemLogService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface SystemLogService {
    void schema();

    void activate();

    boolean isActive();

    Path root();

    void record(String level, String category, String module, String message, Throwable error, int status, long duration);

    void record(String level, String category, String module, String message, Throwable error, int status, long duration, String externalStack);

    void persist(Map<String, Object> row);

    void recoverSpool() throws IOException;

    Map<String, Object> search(Map<String, String> values);

    /** Authenticated, session-scoped pagination. Non-HTTP callers retain the live search contract. */
    default Map<String,Object> search(Map<String,String> values, String session) {
        return search(values);
    }

    Map<String, Object> detail(String id);

    int queued();

    void close();

    public static final ThreadLocal<Boolean> MUTED=ThreadLocal.withInitial(()->false);
}
