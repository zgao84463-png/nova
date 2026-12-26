package com.shortdrama.tools;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/** 独立部署工具：将当前发布的静态构建资源上传到 R2，不启动 Web 服务、不修改业务数据库。 */
public final class StaticAssetPublisher {
    private StaticAssetPublisher() { }

    /** 从服务器私有配置读取现有 R2 凭据，只上传新版本目录，日志不输出任何凭据。 */
    public static void main(String[] args) throws Exception {
        // 独立启动没有 Spring Boot 日志初始化，显式关闭 SDK/属性解析的调试输出。
        ((ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME))
            .setLevel(ch.qos.logback.classic.Level.WARN);
        if (args.length != 3 || !args[2].matches("nova/site/[A-Za-z0-9_-]{1,80}")) {
            throw new IllegalArgumentException("用法：配置文件 frontend目录 nova/site/发布版本");
        }
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource(args[0]));
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addLast(new PropertiesPropertySource("deployment", yaml.getObject()));
        com.shortdrama.config.R2SecretEnvelope.enhance(env);
        Path assets = Paths.get(args[1]).toRealPath();
        List<Path> files;
        try (Stream<Path> entries = Files.walk(assets)) {
            files = entries.filter(Files::isRegularFile)
                .filter(file -> !assets.relativize(file).toString().equals("index.html"))
                .sorted().collect(Collectors.toList());
        }
        if (files.isEmpty()) throw new IllegalArgumentException("没有构建资源");
        // 先检查完整清单，防止错误路径或意外文件被公开上传。
        for (Path file : files) {
            String name = assets.relativize(file).toString().replace('\\', '/');
            if (!file.toRealPath().startsWith(assets) || !(name.matches("assets/[A-Za-z0-9_.-]+\\.(js|css)")
                    || name.equals("favicon.svg") || name.equals("nova-oauth-logo.png"))) {
                throw new IllegalArgumentException("资源目录含非预期公开文件");
            }
        }
        URI endpoint = URI.create(required(env, "app.r2.endpoint"));
        if (!"https".equals(endpoint.getScheme())) throw new IllegalArgumentException("R2 端点必须使用 HTTPS");
        try (S3Client client = S3Client.builder().endpointOverride(endpoint).region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                    required(env, "app.r2.access-key-id"), required(env, "app.r2.secret-access-key"))))
                .httpClientBuilder(UrlConnectionHttpClient.builder()).forcePathStyle(true).build()) {
            for (Path file : files) {
                String name = assets.relativize(file).toString().replace('\\', '/');
                boolean compress = !name.endsWith(".png");
                byte[] body;
                if (compress) {
                    ByteArrayOutputStream compressed = new ByteArrayOutputStream();
                    try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) { Files.copy(file, gzip); }
                    body = compressed.toByteArray();
                } else body = Files.readAllBytes(file);
                String key = args[2] + "/" + name;
                String type = name.endsWith(".js") ? "application/javascript" : name.endsWith(".css") ? "text/css"
                    : name.endsWith(".svg") ? "image/svg+xml" : "image/png";
                client.putObject(PutObjectRequest.builder().bucket(required(env, "app.r2.bucket")).key(key)
                    .contentType(type).contentEncoding(compress ? "gzip" : null)
                    .cacheControl("public, max-age=2592000, immutable").build(), RequestBody.fromBytes(body));
                System.out.println("已上传 " + key + "，传输 " + body.length + " 字节");
            }
        }
    }

    /** 缺少配置时只报告属性名，避免把密钥或环境变量写入部署日志。 */
    private static String required(StandardEnvironment env, String key) {
        String value = env.getProperty(key);
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException("缺少配置：" + key);
        return value;
    }
}
