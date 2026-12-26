package com.shortdrama.config;

import java.net.*;
import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.client.RestTemplate;

/**
 * Google OAuth2 的服务器端网络配置。
 * 浏览器能访问 Google 不代表 Java 能直连；令牌、用户资料和公钥请求统一使用此配置。
 * 代理为可选项，始终保留 HTTPS 证书和 OIDC 身份验证。
 */
@Configuration
public class GoogleOAuthConfig {
    /** 配置连接超时、读取超时和可选 HTTP 代理；代理地址不应包含账户凭据。 */
    @Bean
    public RestTemplate googleRestTemplate(@Value("${app.google-proxy-url:}") String proxyUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(15000);
        if (!proxyUrl.trim().isEmpty()) {
            URI uri = URI.create(proxyUrl.trim());
            if (!"http".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getPort() < 1 || uri.getUserInfo() != null) {
                throw new IllegalArgumentException("Google 代理地址需为 http://主机:端口");
            }
            factory.setProxy(new Proxy(Proxy.Type.HTTP, new InetSocketAddress(uri.getHost(), uri.getPort())));
        }
        RestTemplate rest = new RestTemplate(Arrays.asList(
            new FormHttpMessageConverter(), new OAuth2AccessTokenResponseHttpMessageConverter(),
            // Nimbus 获取 Google JWK 时按 String 读取 JSON；没有该转换器会误用 Jackson 将对象反序列化为 String。
            new StringHttpMessageConverter(), new MappingJackson2HttpMessageConverter()));
        rest.setRequestFactory(factory);
        rest.setErrorHandler(new OAuth2ErrorResponseErrorHandler());
        return rest;
    }

    /** OIDC 读取用户资料时复用与令牌交换相同的网络设置。 */
    @Bean
    public OidcUserService googleOidcUserService(@Qualifier("googleRestTemplate") RestTemplate googleRestTemplate) {
        DefaultOAuth2UserService users = new DefaultOAuth2UserService();
        users.setRestOperations(googleRestTemplate);
        OidcUserService oidc = new OidcUserService();
        oidc.setOauth2UserService(users);
        return oidc;
    }

    /** 公钥下载也经过同一网络配置；保留签名、发行者、受众和有效期校验。 */
    @Bean
    public JwtDecoderFactory<ClientRegistration> googleJwtDecoderFactory(@Qualifier("googleRestTemplate") RestTemplate googleRestTemplate) {
        return registration -> {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(registration.getProviderDetails().getJwkSetUri())
                .restOperations(googleRestTemplate).build();
            decoder.setJwtValidator(new OidcIdTokenValidator(registration));
            return decoder;
        };
    }
}
