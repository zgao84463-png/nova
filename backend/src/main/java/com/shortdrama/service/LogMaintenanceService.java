package com.shortdrama.service;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.*;

/** LogMaintenanceService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface LogMaintenanceService {
    void scheduled();

    void recovery();

    void start();

    int archiveExpired(LocalDate today) throws Exception;

    Map<String, Object> status();

    Map<String, Object> archives(Map<String, String> values);

    Map<String, Object> archivedDetail(String id, int page, int size, String query) throws Exception;

    void close();
}
