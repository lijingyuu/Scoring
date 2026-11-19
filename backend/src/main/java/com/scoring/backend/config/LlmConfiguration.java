package com.scoring.backend.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * LlmProperties 注册入口。
 * 既有 @ConfigurationProperties 集中注册在 WebMvcConfig（本任务约束不改动既有 Java 文件），
 * 故按同款 @EnableConfigurationProperties 模式单独开一个注册类。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(LlmProperties.class)
public class LlmConfiguration {
}
