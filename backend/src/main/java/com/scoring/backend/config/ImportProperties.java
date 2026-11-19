package com.scoring.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 秩序册导入运行时配置（实施方案 §7）：文件落地目录与草稿过期清理开关。
 * 解析/抽取/提交的配额与大小上限复用 {@link LlmProperties.Quota}，此处不重复定义。
 */
@ConfigurationProperties(prefix = "import")
public class ImportProperties {

    /** 上传文件落地目录（{jobId}{ext}），默认相对进程工作目录的 data/import */
    private String storageDirectory = "./data/import";

    /** 过期草稿定时清理开关；默认关闭，避免 CI / 本地测试意外删除文件 */
    private boolean purgeEnabled = false;

    /** 清理任务 cron（purgeEnabled=true 时生效），默认每日 03:00 */
    private String purgeCron = "0 0 3 * * *";

    public String getStorageDirectory() {
        return storageDirectory;
    }

    public void setStorageDirectory(String storageDirectory) {
        this.storageDirectory = storageDirectory;
    }

    public boolean isPurgeEnabled() {
        return purgeEnabled;
    }

    public void setPurgeEnabled(boolean purgeEnabled) {
        this.purgeEnabled = purgeEnabled;
    }

    public String getPurgeCron() {
        return purgeCron;
    }

    public void setPurgeCron(String purgeCron) {
        this.purgeCron = purgeCron;
    }
}
