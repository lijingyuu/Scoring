package com.scoring.backend.config;

import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AI 导入装配：配置注册、专用解析线程池、解析器 bean 与定时任务开关。
 * 项目此前无 @Scheduled 先例，这里集中开启；实际清理任务由
 * {@code ImportPurgeScheduler} 受 {@code import.purge-enabled} 控制。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ImportProperties.class)
@EnableScheduling
public class ImportConfiguration {

    /** 实施方案 §7：解析并发 2，排队 8；超出入队即拒绝（job 置 FAILED BUSY） */
    public static final int IMPORT_POOL_SIZE = 2;
    public static final int IMPORT_QUEUE_CAPACITY = 8;

    @Bean(destroyMethod = "shutdown")
    public ExecutorService tournamentImportExecutor() {
        ThreadFactory factory = new ThreadFactory() {
            private final AtomicInteger seq = new AtomicInteger();

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "tournament-import-" + seq.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        };
        return new ThreadPoolExecutor(IMPORT_POOL_SIZE, IMPORT_POOL_SIZE,
                0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(IMPORT_QUEUE_CAPACITY),
                factory,
                new ThreadPoolExecutor.AbortPolicy());
    }

    /** 解析层无状态、无 Spring 依赖；以 bean 形式注入便于服务编排与测试替换 */
    @Bean
    public DocumentParseService documentParseService() {
        return new DocumentParseService();
    }
}
