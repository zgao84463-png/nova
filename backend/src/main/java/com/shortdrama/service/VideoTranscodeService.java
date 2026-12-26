package com.shortdrama.service;

import java.nio.file.*;
import java.io.*;
import java.util.*;

/** VideoTranscodeService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface VideoTranscodeService {
    void transcode(Long jobId);
}
