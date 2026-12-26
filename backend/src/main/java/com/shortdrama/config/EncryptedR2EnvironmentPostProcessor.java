package com.shortdrama.config;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
/** 常规 YAML 加载后，在绑定 R2Properties 前解密可选的 R2 密钥配置。 */
public final class EncryptedR2EnvironmentPostProcessor implements EnvironmentPostProcessor,Ordered {
    @Override public void postProcessEnvironment(ConfigurableEnvironment environment,SpringApplication application){R2SecretEnvelope.enhance(environment);}
    @Override public int getOrder(){return Ordered.HIGHEST_PRECEDENCE+20;}
}
