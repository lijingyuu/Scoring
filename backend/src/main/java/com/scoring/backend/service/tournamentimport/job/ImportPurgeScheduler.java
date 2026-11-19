package com.scoring.backend.service.tournamentimport.job;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 每日过期草稿清理触发器；仅在 import.purge-enabled=true 时注册，
 * 默认关闭避免 CI / 本地测试产生副作用。
 */
@Component
@ConditionalOnProperty(prefix = "import", name = "purge-enabled", havingValue = "true")
public class ImportPurgeScheduler {

    private final ImportPurgeService purgeService;

    public ImportPurgeScheduler(ImportPurgeService purgeService) {
        this.purgeService = purgeService;
    }

    @Scheduled(cron = "${import.purge-cron:0 0 3 * * *}")
    public void purgeExpiredDrafts() {
        purgeService.purgeExpired();
    }
}
