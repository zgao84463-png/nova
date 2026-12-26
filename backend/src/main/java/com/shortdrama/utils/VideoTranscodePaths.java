package com.shortdrama.utils;

import com.shortdrama.entity.TranscodeJobEntity;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import com.shortdrama.service.*;
import com.shortdrama.service.VideoTranscodeService.*;
import static com.shortdrama.service.VideoTranscodeService.*;

/** VideoTranscodeService 使用的无状态校验与值转换，不参与 Spring 注入。 */
public final class VideoTranscodePaths {
    private VideoTranscodePaths() {}
    public static String hlsPrefix(TranscodeJobEntity job) {
        String source = job.getSourcePath();
        String root = "nova/hls/" + job.getDramaId() + "/";
        if (source != null && source.matches("r2:nova/series/[a-f0-9]{32}/original/.+"))
            root = source.substring(3, source.indexOf("/original/")) + "/hls/";
        return root + job.getEpisodeNumber() + "/" + UUID.randomUUID() + "/";
    }
}
