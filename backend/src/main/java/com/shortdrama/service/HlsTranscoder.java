package com.shortdrama.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.TranscodeProperties;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 检查真实音视频格式与关键帧；兼容原片无损切片，其他原片使用受控线程重新编码。 */
@Component
public class HlsTranscoder {
    private static final Logger log = LoggerFactory.getLogger(HlsTranscoder.class);
    private final String ffmpeg, ffprobe;
    private final TranscodeProperties settings;
    private final ObjectMapper json;

    public HlsTranscoder(@Value("${app.ffmpeg-path:ffmpeg}") String ffmpeg, TranscodeProperties settings, ObjectMapper json) {
        this.ffmpeg = ffmpeg; this.settings = settings; this.json = json;
        log.info("FFmpeg 可执行路径：{}", ffmpeg);
        Path executable = Paths.get(ffmpeg);
        String probeName = ffmpeg.toLowerCase(Locale.ROOT).endsWith(".exe") ? "ffprobe.exe" : "ffprobe";
        this.ffprobe = settings.getFfprobePath().trim().isEmpty()
            ? (executable.getParent() == null ? probeName : executable.resolveSibling(probeName).toString()) : settings.getFfprobePath();
    }

    /**
     * On new first episodes only, use aligned 2 s keyframes for two renditions.
     * Stage separately: a failed optional encode must never leak half a playlist.
     */
    public String firstEpisode(Path source, Path work, IntConsumer progress) throws Exception {
        if (!settings.isAdaptiveFirst()) return transcode(source, work, progress);
        JsonNode metadata = probe(source, work);
        JsonNode video = null;
        for (JsonNode track : metadata.path("streams")) {
            if ("video".equals(track.path("codec_type").asText())) { video = track; break; }
        }
        if (video == null || Math.min(video.path("width").asInt(), video.path("height").asInt()) < 540)
            return transcode(source, work, progress);
        Path stage = Files.createTempDirectory(work, "adaptive-");
        double duration = metadata.path("format").path("duration").asDouble(0);
        try {
            run(source, stage, false, duration, p -> progress.accept(15 + (p-15)*2/3), "main");
            run(source, stage, false, duration, p -> progress.accept(45 + (p-15)/3), "mobile");
            HlsLadder.write(stage);
        } catch (IOException | IllegalStateException ex) {
            log.warn("Adaptive first episode unavailable, using single rendition ({})", ex.getClass().getSimpleName());
            return transcode(source, work, progress);
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(stage, "*.{m3u8,ts}")) {
            for (Path file : files) Files.move(file, work.resolve(file.getFileName()));
        }
        return "adaptive";
    }

    /** 返回实际处理方式；快速切片失败时清理未发布分片，自动回退到编码。 */
    public String transcode(Path source, Path work, IntConsumer progress) throws Exception {
        JsonNode metadata = probe(source, work);
        double duration = metadata.path("format").path("duration").asDouble(0);
        boolean copy = "auto".equals(settings.getMode()) && compatible(metadata) && shortKeyframes(source, work, duration);
        if (copy) {
            try { run(source, work, true, duration, progress); return "copy"; }
            catch (IOException | IllegalStateException failure) {
                log.info("快速切片失败，回退 H.264 编码");
                try (DirectoryStream<Path> files = Files.newDirectoryStream(work, "segment-*.ts")) {
                    for (Path file : files) Files.deleteIfExists(file);
                }
                Files.deleteIfExists(work.resolve("index.m3u8"));
            }
        }
        run(source, work, false, duration, progress); return "encode";
    }

    /** 探测工具缺失或无法识别时关闭快速路径，仍允许 FFmpeg 正常编码。 */
    private JsonNode probe(Path source, Path work) throws InterruptedException {
        Path output = work.resolve("probe.json");
        try {
            if (probeProcess(Arrays.asList(ffprobe, "-v", "error", "-show_format", "-show_streams", "-of", "json", source.toString()), output, work))
                return json.readTree(output.toFile());
        } catch (IOException ignored) { }
        return json.createObjectNode();
    }

    /** 仅接受常见 MP4/MOV 容器、8 位 H.264 和 AAC；旋转或异常时间轴交给编码路径。 */
    private boolean compatible(JsonNode metadata) {
        if (!metadata.path("format").path("format_name").asText().contains("mp4")) return false;
        JsonNode video = null, audio = null;
        for (JsonNode stream : metadata.path("streams")) {
            if ("video".equals(stream.path("codec_type").asText()) && video == null) video = stream;
            if ("audio".equals(stream.path("codec_type").asText()) && audio == null) audio = stream;
        }
        if (video == null || !"h264".equals(video.path("codec_name").asText()) || !"yuv420p".equals(video.path("pix_fmt").asText())) return false;
        if (video.path("width").asInt() % 2 != 0 || video.path("height").asInt() % 2 != 0) return false;
        if (Math.abs(video.path("tags").path("rotate").asDouble(0)) > 0.01) return false;
        for (JsonNode side : video.path("side_data_list")) if (Math.abs(side.path("rotation").asDouble(0)) > 0.01) return false;
        return audio == null || "aac".equals(audio.path("codec_name").asText());
    }

    /** 流式检查全片关键帧间隔；长 GOP 不直接切片，避免 HLS 分片过长和切集等待。 */
    private boolean shortKeyframes(Path source, Path work, double duration) throws InterruptedException {
        if (!Double.isFinite(duration) || duration <= 0) return false;
        Path output = work.resolve("keyframes.csv");
        try {
            if (!probeProcess(Arrays.asList(ffprobe, "-v", "error", "-select_streams", "v:0", "-show_packets",
                    "-show_entries", "packet=pts_time,flags", "-of", "csv=p=0", source.toString()), output, work)) return false;
            double first = -1, previous = -1;
            try (BufferedReader reader = Files.newBufferedReader(output)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] values = line.split(",");
                    if (values.length < 2 || !values[1].contains("K")) continue;
                    double time = Double.parseDouble(values[0]);
                    if (!Double.isFinite(time) || time < 0 || (previous >= 0 && (time <= previous || time - previous > 2.5))) return false;
                    if (first < 0) first = time;
                    previous = time;
                }
            }
            return first >= 0 && first <= 0.1 && duration - previous <= 2.5;
        } catch (IOException | NumberFormatException failure) { return false; }
    }

    private boolean probeProcess(List<String> command, Path output, Path work) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectOutput(output.toFile()).redirectError(work.resolve("probe.log").toFile()).start();
        try { return process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0; }
        finally { stop(process); }
    }

    /** 使用 FFmpeg 的实际处理时间更新进度，而非在编码期间一直显示固定百分比。 */
    private void run(Path source, Path work, boolean copy, double duration, IntConsumer progress) throws Exception {
        run(source, work, copy, duration, progress, null);
    }
    private void run(Path source, Path work, boolean copy, double duration, IntConsumer progress, String variant) throws Exception {
        boolean mobile = "mobile".equals(variant);
        int seconds = variant == null ? settings.getSegmentSeconds() : 2;
        Path manifest = work.resolve(variant == null ? "index.m3u8" : variant + ".m3u8");
        String segment = (variant == null ? "segment" : variant) + "-%05d.ts";
        List<String> command = new ArrayList<>(Arrays.asList(ffmpeg, "-nostdin", "-hide_banner", "-y", "-filter_threads", "1",
            "-threads", String.valueOf(settings.effectiveThreads()), "-i", source.toString(), "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn"));
        if (copy) command.addAll(Arrays.asList("-c:v", "copy", "-c:a", "copy"));
        else command.addAll(Arrays.asList("-c:v", "libx264", "-preset", settings.getPreset(), "-crf", String.valueOf(mobile ? Math.max(26,settings.getCrf()+3) : settings.getCrf()),
            "-threads", String.valueOf(settings.effectiveThreads()), "-pix_fmt", "yuv420p", "-vf", mobile ?
                "scale='if(gte(iw,ih),-2,360)':'if(gte(iw,ih),360,-2)'" : "scale=trunc(iw/2)*2:trunc(ih/2)*2",
            "-c:a", "aac", "-b:a", mobile ? "80k" : "128k", "-force_key_frames", "expr:gte(t,n_forced*" + seconds + ")"));
        if (variant != null) command.addAll(Arrays.asList("-sc_threshold","0","-flags","+cgop"));
        if (mobile) command.addAll(Arrays.asList("-maxrate","700k","-bufsize","1400k"));
        command.addAll(Arrays.asList("-f", "hls", "-hls_time", String.valueOf(seconds), "-hls_list_size", "0",
            "-hls_playlist_type", "vod", "-hls_flags", "independent_segments", "-hls_segment_filename", work.resolve(segment).toString(),
            "-progress", "pipe:1", "-nostats", manifest.toString()));
        Path progressFile = work.resolve("progress.log");
        Process process = new ProcessBuilder(command).redirectOutput(progressFile.toFile()).redirectError(work.resolve(copy ? "ffmpeg-copy.log" : "ffmpeg.log").toFile()).start();
        log.info("HLS 处理方式：{}，编码线程：{}", copy ? "直接切片" : settings.getPreset() + " 编码", settings.effectiveThreads());
        long deadline = System.nanoTime() + TimeUnit.HOURS.toNanos(2);
        progress.accept(15);
        try (RandomAccessFile reader = new RandomAccessFile(progressFile.toFile(), "r")) {
            while (!process.waitFor(1, TimeUnit.SECONDS)) {
                if (System.nanoTime() > deadline) throw new IllegalStateException("转码超时，请检查视频或服务器资源");
                String line;
                while ((line = reader.readLine()) != null) if (line.startsWith("out_time_us=") && duration > 0) {
                    try { progress.accept(15 + (int)Math.min(45, Math.max(0, Long.parseLong(line.substring(12)) / 1000000.0 / duration * 45))); }
                    catch (NumberFormatException ignored) { }
                }
            }
            if (process.exitValue() != 0 || !Files.isRegularFile(manifest))
                throw new IllegalStateException("FFmpeg 转码失败，请检查原片视频轨道及 H.264/AAC 支持");
            progress.accept(60);
        } finally { stop(process); }
    }

    /** 强制结束后等进程退出，防止仍在写入时删除临时目录。 */
    private static void stop(Process process) {
        if (!process.isAlive()) return;
        process.destroyForcibly(); boolean interrupted = false;
        while (process.isAlive()) try { process.waitFor(); } catch (InterruptedException e) { interrupted = true; }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
