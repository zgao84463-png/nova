package com.shortdrama.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Cloudflare R2 后端配置；访问密钥不返回前端，也不存入业务表。 */
@ConfigurationProperties(prefix = "app.r2")
public class R2Properties {
    private boolean enabled;
    private String accessKeyId = "", secretAccessKey = "", bucket = "", endpoint = "", publicDomain = "";
    private String playbackMode = "proxy";
    public String getPlaybackMode() { return playbackMode; }
    public void setPlaybackMode(String v) { playbackMode = v; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public String getAccessKeyId() { return accessKeyId; }
    public void setAccessKeyId(String v) { accessKeyId = v; }
    public String getSecretAccessKey() { return secretAccessKey; }
    public void setSecretAccessKey(String v) { secretAccessKey = v; }
    public String getBucket() { return bucket; }
    public void setBucket(String v) { bucket = v; }
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String v) { endpoint = v; }
    public String getPublicDomain() { return publicDomain; }
    public void setPublicDomain(String v) { publicDomain = v; }
}
