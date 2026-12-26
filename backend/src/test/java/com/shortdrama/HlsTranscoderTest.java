package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.TranscodeProperties;
import com.shortdrama.service.HlsTranscoder;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** 使用真实 FFmpeg 验证快速路径、格式回退和分片可独立解码；不访问 R2 或业务数据库。 */
class HlsTranscoderTest {
    @TempDir Path root;
    private final String ffmpeg = System.getenv().getOrDefault("FFMPEG_PATH", "ffmpeg");

    private Path source(String name, int gop, String pixel, boolean audio) throws Exception {
        Path source = root.resolve(name);
        List<String> command = new ArrayList<>(Arrays.asList(ffmpeg, "-hide_banner", "-y", "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=30"));
        if (audio) command.addAll(Arrays.asList("-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000"));
        command.addAll(Arrays.asList("-t", "18", "-c:v", "libx264", "-preset", "veryfast", "-threads", "2", "-pix_fmt", pixel,
            "-g", String.valueOf(gop), "-keyint_min", String.valueOf(gop), "-sc_threshold", "0"));
        if (audio) command.addAll(Arrays.asList("-c:a", "aac"));
        command.add(source.toString()); run(command); return source;
    }
    private void run(List<String> command) throws Exception {
        Path log = root.resolve("test-ffmpeg.log");
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(60, TimeUnit.SECONDS), "FFmpeg 超时");
            assertEquals(0, process.exitValue(), () -> { try { return new String(Files.readAllBytes(log)); } catch (Exception e) { return e.toString(); } });
        } finally { if (process.isAlive()) { process.destroyForcibly(); process.waitFor(); } }
    }
    private HlsTranscoder encoder(TranscodeProperties settings) { return new HlsTranscoder(ffmpeg, settings, new ObjectMapper()); }
    private void playable(Path work) throws Exception {
        String playlist = new String(Files.readAllBytes(work.resolve("index.m3u8")), "UTF-8");
        assertTrue(playlist.contains("#EXT-X-ENDLIST")); assertTrue(playlist.contains("#EXT-X-INDEPENDENT-SEGMENTS"));
        int count = 0;
        try (DirectoryStream<Path> segments = Files.newDirectoryStream(work, "*.ts")) {
            for (Path segment : segments) { run(Arrays.asList(ffmpeg, "-v", "error", "-xerror", "-i", segment.toString(), "-f", "null", "-")); count++; }
        }
        assertTrue(count >= 3, "18 秒测试视频应生成至少三段 HLS");
    }
    @Test void compatibleMp4UsesCopyAndBothPathsProduceDecodableHls() throws Exception {
        Path source = source("compatible.mp4", 60, "yuv420p", true);
        TranscodeProperties settings = new TranscodeProperties(); settings.setEncoderThreads(2);
        Path copy = Files.createDirectory(root.resolve("copy"));
        long begin = System.nanoTime();
        assertEquals("copy", encoder(settings).transcode(source, copy, p -> { }));
        long copyMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        playable(copy);
        settings.setMode("encode"); Path encoded = Files.createDirectory(root.resolve("encoded"));
        List<Integer> progress = new ArrayList<>(); begin = System.nanoTime();
        assertEquals("encode", encoder(settings).transcode(source, encoded, progress::add));
        long encodeMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        playable(encoded); assertEquals(60, progress.get(progress.size() - 1));
        System.out.println("HLS_BENCHMARK 18s 640x360: auto=" + copyMillis + "ms, encode=" + encodeMillis + "ms");
    }
    @Test void longGopFallsBackToEncode() throws Exception {
        Path source = source("long-gop.mp4", 360, "yuv420p", false);
        Path work = Files.createDirectory(root.resolve("long"));
        assertEquals("encode", encoder(new TranscodeProperties()).transcode(source, work, p -> { })); playable(work);
    }
    @Test void incompatiblePixelFormatIsConvertedToBrowserCompatibleHls() throws Exception {
        Path source = source("444.mp4", 60, "yuv444p", true);
        Path work = Files.createDirectory(root.resolve("444"));
        assertEquals("encode", encoder(new TranscodeProperties()).transcode(source, work, p -> { })); playable(work);
    }
    @Test void missingProbeStillEncodesAndInvalidVideoNeverPublishesPlaylist() throws Exception {
        Path source = source("no-probe.mp4", 60, "yuv420p", false);
        TranscodeProperties settings = new TranscodeProperties(); settings.setFfprobePath(root.resolve("missing-ffprobe.exe").toString());
        Path work = Files.createDirectory(root.resolve("fallback"));
        assertEquals("encode", encoder(settings).transcode(source, work, p -> { })); playable(work);
        Path invalid = root.resolve("invalid.mp4"); Files.write(invalid, new byte[] {1, 2, 3});
        Path bad = Files.createDirectory(root.resolve("invalid"));
        assertThrows(IllegalStateException.class, () -> encoder(settings).transcode(invalid, bad, p -> { }));
        assertFalse(Files.exists(bad.resolve("index.m3u8")));
    }
}
