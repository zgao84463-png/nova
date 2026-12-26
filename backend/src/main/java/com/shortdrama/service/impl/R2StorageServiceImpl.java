package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import static com.shortdrama.utils.R2Keys.*;

import com.shortdrama.config.R2Properties;
import com.shortdrama.config.SiteWorkspaceContext;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.file.Path;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import java.time.Duration;
import java.time.LocalDate;
import java.util.*;
import javax.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.*;

/** 通过 S3 兼容 API 读写 R2；文件上传经过后端，不向浏览器暴露密钥。 */
@Service("r2StorageService")
public class R2StorageServiceImpl implements R2StorageService {
    private static final Logger log = LoggerFactory.getLogger(R2StorageServiceImpl.class);
    private final R2Properties config;
    private volatile S3Client client;
    private final R2MultipartUploader multipart = new R2MultipartUploader();
    @Value("${app.frontend-url}") private String frontendUrl;
    public R2StorageServiceImpl(R2Properties config) { this.config = config; }

    /** 返回可公开展示的连接状态，不包含任何凭证。 */
    @Override
    public Map<String, Object> settings() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("provider", "cloudflare"); result.put("enabled", config.isEnabled());
        result.put("bucket", config.getBucket()); result.put("publicDomain", config.getPublicDomain());
        result.put("playbackMode", config.getPlaybackMode());
        return result;
    }

    /** 延迟构建客户端，区域 auto、路径式寻址符合 Cloudflare R2 要求。 */
    private synchronized S3Client s3() {
        if (!config.isEnabled() || config.getAccessKeyId().isEmpty() || config.getSecretAccessKey().isEmpty()
                || config.getBucket().isEmpty() || config.getEndpoint().isEmpty() || config.getPublicDomain().isEmpty())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "请先在后端配置 R2 对象存储");
        if (client == null) client = S3Client.builder()
            .endpointOverride(URI.create(config.getEndpoint())).region(Region.of("auto"))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(config.getAccessKeyId(), config.getSecretAccessKey())))
            .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
            .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(15)).socketTimeout(Duration.ofMinutes(5)))
            .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofMinutes(30)).apiCallAttemptTimeout(Duration.ofMinutes(15)))
            .build();
        return client;
    }

    /** 构造唯一对象键，上传不会覆盖桶中同名文件。 */
    @Override
    public String newKey(String originalName) {
        String safe = originalName.replaceAll("[\\\\/\\p{Cntrl}]", "_");
        if (safe.length() > 150) safe = safe.substring(safe.length() - 150);
        return "nova/uploads/" + LocalDate.now() + "/" + UUID.randomUUID() + "/" + safe;
    }

    @Override
    public boolean proxyPlayback() { return !"cdn".equalsIgnoreCase(config.getPlaybackMode()); }

    /** 读取本站重新编码的图片，固定类型和 nosniff，绝不代理任意桶对象。 */
    @Override
    public ResponseEntity<?> serveImage(String key, String mime) {
        key=logicalKey(key);validateKey(key);
        if (!key.matches("nova/images/[a-f0-9]{32}\\.(png|jpg)") ||
                !("image/png".equals(mime) || "image/jpeg".equals(mime)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片对象无效");
        if (!proxyPlayback()) return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(publicUrl(key))).build();
        try {
            software.amazon.awssdk.core.ResponseInputStream<GetObjectResponse> stream = s3().getObject(
                GetObjectRequest.builder().bucket(config.getBucket()).key(objectKey(key)).build());
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(mime)).contentLength(stream.response().contentLength())
                .header("Cache-Control", "public, max-age=86400").header("X-Content-Type-Options", "nosniff")
                .body(new InputStreamResource(stream));
        } catch (ResponseStatusException e) { throw e; }
        catch (S3Exception e) {
            if (e.statusCode() == 404) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "图片对象不存在");
            throw failure("读取图片", e);
        } catch (Exception e) { throw failure("读取图片", e); }
    }

    /** CDN 模式直接跳转到公开播放地址；仅代理模式读取视频和重写 HLS 清单。 */
    @Override
    public ResponseEntity<?> serve(String key, String range, String playlistBase) {
        key=logicalKey(key);validateKey(key);
        String lower = key.toLowerCase(Locale.ROOT);
        if (!lower.matches(".*\\.(mp4|mov|mkv|webm|avi|m4v|ts|m3u8)$"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "只允许预览视频及 HLS 文件");
        if (range != null && !range.matches("bytes=(\\d+-\\d*|-\\d+)"))
            throw new ResponseStatusException(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE, "Range 格式无效");
        // 权限由调用入口校验；CDN 模式下旧播放入口和后台预览也不读取 R2 视频字节。
        // 公开 CDN 链接可被分享；强付费保护需另外接入 CDN 签名校验。
        if (!proxyPlayback()) return ResponseEntity.status(HttpStatus.FOUND)
            .location(URI.create(publicUrl(key))).header("Cache-Control", "private, no-store").build();
        try {
            if (key.toLowerCase(Locale.ROOT).endsWith(".m3u8")) {
                byte[] content;
                try (InputStream input = s3().getObject(GetObjectRequest.builder().bucket(config.getBucket()).key(objectKey(key)).build())) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (bytes.size() + count > 1024 * 1024) throw new IOException("清单文件过大");
                        bytes.write(buffer, 0, count);
                    }
                    content = bytes.toByteArray();
                }
                String folder = key.substring(0, key.lastIndexOf('/') + 1);
                StringBuilder playlist = new StringBuilder();
                for (String line : new String(content, StandardCharsets.UTF_8).split("\\r?\\n")) {
                    // 本站转码清单只引用同目录 ts 分片；禁止代理任意外部地址。
                    if (!line.trim().isEmpty() && !line.startsWith("#")) {
                        if (!line.matches("[a-zA-Z0-9_.-]+\\.(ts|m3u8)"))
                            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "预览只支持本站生成的同目录 HLS 清单");
                        line = playlistBase + URLEncoder.encode(folder + line, "UTF-8").replace("+", "%20");
                    }
                    playlist.append(line).append('\n');
                }
                return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.apple.mpegurl"))
                    .header("Cache-Control", "private, max-age=60").body(playlist.toString().getBytes(StandardCharsets.UTF_8));
            }
            software.amazon.awssdk.core.ResponseInputStream<GetObjectResponse> stream = s3().getObject(
                GetObjectRequest.builder().bucket(config.getBucket()).key(objectKey(key)).range(range).build());
            GetObjectResponse data = stream.response();
            // 按视频扩展名固定 MIME，避免桶中恶意 Content-Type 在本站来源执行 HTML。
            String mime = lower.endsWith(".ts") ? "video/mp2t" : lower.endsWith(".webm") ? "video/webm"
                : lower.endsWith(".mov") ? "video/quicktime" : lower.endsWith(".mkv") ? "video/x-matroska"
                : lower.endsWith(".avi") ? "video/x-msvideo" : "video/mp4";
            ResponseEntity.BodyBuilder result = ResponseEntity.status(range == null ? HttpStatus.OK : HttpStatus.PARTIAL_CONTENT)
                .contentType(MediaType.parseMediaType(mime))
                .contentLength(data.contentLength()).header("Accept-Ranges", "bytes").header("Cache-Control", "private, max-age=86400, immutable");
            if (data.contentRange() != null) result.header("Content-Range", data.contentRange());
            return result.body(new InputStreamResource(stream));
        } catch (ResponseStatusException e) { throw e; }
        catch (S3Exception e) {
            if (e.statusCode() == 404) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "视频对象不存在");
            if (e.statusCode() == 416) throw new ResponseStatusException(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE, "超出视频范围");
            throw failure("读取播放内容", e);
        } catch (Exception e) { throw failure("读取播放内容", e); }
    }

    /** 将本地暂存文件流式上传，完整成功后才返回 CDN 地址。 */
    @Override
    public String put(String key, Path file, String contentType) {
        key=logicalKey(key);validateKey(key);
        try {
            long size = java.nio.file.Files.size(file);
            if (size >= R2MultipartUploader.THRESHOLD) multipart.upload(s3(), config.getBucket(), objectKey(key), file, size, contentType);
            else s3().putObject(PutObjectRequest.builder().bucket(config.getBucket()).key(objectKey(key))
                .contentType(contentType).cacheControl("public, max-age=31536000, immutable").build(), RequestBody.fromFile(file));
            return publicUrl(key);
        } catch (ResponseStatusException e) { throw e; }
        catch (Exception e) { throw failure("上传对象", e); }
    }

    /** 从 R2 下载转码输入，调用者负责清理暂存文件。 */
    /** 只上传加密日志归档；禁止公共缓存，并验证对象大小及摘要元数据后允许本地清理。 */
    @Override
    public void putLogArchive(String key,Path encrypted,String sha256) {
        if(!key.matches("nova/log-archives/[0-9]{4}-[0-9]{2}-[0-9]{2}/[a-f0-9]{32}\\.nlog"))bad("日志归档路径无效");
        try {
            long size=java.nio.file.Files.size(encrypted);
            s3().putObject(PutObjectRequest.builder().bucket(config.getBucket()).key(objectKey(key)).contentType("application/octet-stream")
                .cacheControl("private, no-store").metadata(Collections.singletonMap("sha256",sha256)).build(),RequestBody.fromFile(encrypted));
            HeadObjectResponse stored=s3().headObject(HeadObjectRequest.builder().bucket(config.getBucket()).key(objectKey(key)).build());
            if(stored.contentLength()!=size||!sha256.equals(stored.metadata().get("sha256")))throw new IllegalStateException("R2 日志归档校验失败，本地日志保留");
        }catch(Exception e){throw failure("归档日志",e);}
    }

    /** 从 R2 下载转码输入，调用者负责清理暂存文件。 */
    @Override
    public void download(String key, Path destination) {
        key=logicalKey(key);validateKey(key);
        try { s3().getObject(GetObjectRequest.builder().bucket(config.getBucket()).key(objectKey(key)).build(), destination); }
        catch (ResponseStatusException e) { throw e; }
        catch (Exception e) { throw failure("读取转码原片", e); }
    }

    /** 分页浏览桶内容；continuationToken 是 R2 返回的不透明分页游标。 */
    @Override
    public Map<String, Object> list(String prefix, String token) {
        if (prefix.length() > 1024 || prefix.matches("(?s).*\\p{Cntrl}.*")) bad("搜索前缀无效");
        try {
            ListObjectsV2Response response = s3().listObjectsV2(ListObjectsV2Request.builder()
                .bucket(config.getBucket()).prefix(objectKey(prefix)).maxKeys(100)
                .continuationToken(token == null || token.isEmpty() ? null : token).build());
            List<Map<String, Object>> items = new ArrayList<>();
            for (S3Object object : response.contents()) {
                Map<String, Object> item = new LinkedHashMap<>();
                if(SiteWorkspaceContext.primary()&&object.key().startsWith("sites/"))continue;
                item.put("key", logicalKey(object.key())); item.put("size", object.size());
                item.put("modified", object.lastModified().toString()); item.put("url", publicUrl(object.key())); items.add(item);
            }
            Map<String, Object> result = new LinkedHashMap<>(); result.put("items", items);
            result.put("nextToken", response.nextContinuationToken()); return result;
        } catch (ResponseStatusException e) { throw e; }
        catch (Exception e) { throw failure("读取存储文件列表", e); }
    }

    /** 使用 HEAD 验证待绑定文件确实存在。 */
    @Override
    public HeadObjectResponse head(String key) {
        key=logicalKey(key);validateKey(key);
        try { return s3().headObject(HeadObjectRequest.builder().bucket(config.getBucket()).key(objectKey(key)).build()); }
        catch (NoSuchKeyException e) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "对象不存在"); }
        catch (S3Exception e) {
            if (e.statusCode() == 404) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "对象不存在");
            throw failure("检查存储文件", e);
        } catch (ResponseStatusException e) { throw e; }
        catch (Exception e) { throw failure("检查存储文件", e); }
    }

    /** 精确删除一个对象；关联保护由管理服务在调用前执行。 */
    @Override
    public void delete(String key) {
        key=logicalKey(key);validateKey(key);
        try { s3().deleteObject(DeleteObjectRequest.builder().bucket(config.getBucket()).key(objectKey(key)).build()); }
        catch (ResponseStatusException e) { throw e; }
        catch (Exception e) { throw failure("删除存储文件", e); }
    }

    /** 仅清理精确素材或 HLS 版本目录；分页批删，不允许桶根目录、整剧或整集目录。 */
    @Override
    public void deletePrefix(String prefix) {
        if (prefix == null || !prefix.matches("nova/series/[a-f0-9]{32}/(original/[a-f0-9]{32}/|hls/[0-9]{1,6}/[a-f0-9-]{32,36}/)")) bad("删除目录必须为单个素材或 HLS 版本");
        try {
            String token = null;
            do {
                ListObjectsV2Response page = s3().listObjectsV2(ListObjectsV2Request.builder().bucket(config.getBucket()).prefix(objectKey(prefix)).maxKeys(1000).continuationToken(token).build());
                List<ObjectIdentifier> keys = new ArrayList<>();
                for (S3Object object : page.contents()) {
                    if (!object.key().startsWith(objectKey(prefix))) throw new IllegalStateException("对象路径越界");
                    keys.add(ObjectIdentifier.builder().key(object.key()).build());
                }
                if (!keys.isEmpty()) {
                    DeleteObjectsResponse deleted = s3().deleteObjects(DeleteObjectsRequest.builder().bucket(config.getBucket()).delete(Delete.builder().objects(keys).quiet(true).build()).build());
                    if (!deleted.errors().isEmpty()) throw new IllegalStateException("部分云端对象删除失败");
                }
                token = page.nextContinuationToken();
            } while (token != null && !token.isEmpty());
        } catch (ResponseStatusException e) { throw e; }
        catch (Exception e) { throw failure("删除分集目录", e); }
    }

    /** 保留已有跨域规则，只增加当前前端来源的读取权限，供 hls.js 加载清单和分片。 */
    @Override
    public void configurePlaybackCors() {
        try {
            List<CORSRule> rules = new ArrayList<>();
            try { rules.addAll(s3().getBucketCors(GetBucketCorsRequest.builder().bucket(config.getBucket()).build()).corsRules()); }
            catch (S3Exception e) { if (e.statusCode() != 404) throw e; }
            String origin = URI.create(frontendUrl).getScheme() + "://" + URI.create(frontendUrl).getAuthority();
            rules.removeIf(rule -> "nova-playback".equals(rule.id()));
            rules.add(CORSRule.builder().id("nova-playback").allowedOrigins(com.shortdrama.utils.FrontendOrigins.includeArray(new String[]{origin})).allowedMethods("GET", "HEAD")
                .allowedHeaders("Range").exposeHeaders("Content-Length", "Content-Range", "Accept-Ranges", "ETag").maxAgeSeconds(3600).build());
            s3().putBucketCors(PutBucketCorsRequest.builder().bucket(config.getBucket())
                .corsConfiguration(CORSConfiguration.builder().corsRules(rules).build()).build());
        } catch (ResponseStatusException e) { throw e; }
        catch (Exception e) { throw failure("配置 HLS 播放跨域", e); }
    }

    /** 对路径每一段编码，支持中文、空格以及特殊字符文件名。 */
    @Override
    public String publicUrl(String key) {
        key=objectKey(key);
        String domain = config.getPublicDomain().replaceAll("/+$", "");
        if (!domain.startsWith("https://")) domain = "https://" + domain;
        StringBuilder url = new StringBuilder(domain);
        try { for (String part : key.split("/", -1)) url.append('/').append(URLEncoder.encode(part, "UTF-8").replace("+", "%20")); }
        catch (Exception e) { throw new IllegalStateException("无法编码视频地址", e); }
        return url.toString();
    }

    private String logicalKey(String key) {
        if(key==null)bad("对象键无效");
        String prefix="sites/"+SiteWorkspaceContext.current()+"/";
        if(key.startsWith("sites/")) {
            if(SiteWorkspaceContext.primary()||!key.startsWith(prefix))bad("对象不属于当前网站");
            return key.substring(prefix.length());
        }
        return key;
    }
    private String objectKey(String key) {
        String local=logicalKey(key);
        return SiteWorkspaceContext.primary()?local:"sites/"+SiteWorkspaceContext.current()+"/"+local;
    }

    /** 禁止使用路径遍历或控制字符对象键。 */
    
    
    private ResponseStatusException failure(String action, Exception e) {
        // 不向用户输出 SDK 请求头、签名、凭证或完整异常内容。
        log.warn("R2 {}失败：{}", action, e instanceof S3Exception ? "HTTP " + ((S3Exception)e).statusCode() + "/" + (((S3Exception)e).awsErrorDetails() == null ? "" : ((S3Exception)e).awsErrorDetails().errorCode()) : e.getClass().getSimpleName());
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, action + (e instanceof S3Exception && ((S3Exception)e).statusCode() == 403
            ? "被 R2 拒绝，请检查凭证对当前桶的操作权限" : "失败，请检查 R2 权限和网络"),e);
    }
    @Override
    @PreDestroy public void close() { multipart.close(); if (client != null) client.close(); }
}
