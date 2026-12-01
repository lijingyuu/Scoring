package com.scoring.backend.domain.vo;

/** GET /ai/config：导入运行时配置展示值；绝不包含 api key（契约 B-Users） */
public class OpsAiConfigVO {

    private Integer dailyParsePerUser;
    private Integer maxFileMb;
    private Integer maxPages;
    private String storageDirectory;
    private Boolean purgeEnabled;
    private Boolean primaryProviderConfigured;

    public Integer getDailyParsePerUser() { return dailyParsePerUser; }
    public void setDailyParsePerUser(Integer dailyParsePerUser) { this.dailyParsePerUser = dailyParsePerUser; }
    public Integer getMaxFileMb() { return maxFileMb; }
    public void setMaxFileMb(Integer maxFileMb) { this.maxFileMb = maxFileMb; }
    public Integer getMaxPages() { return maxPages; }
    public void setMaxPages(Integer maxPages) { this.maxPages = maxPages; }
    public String getStorageDirectory() { return storageDirectory; }
    public void setStorageDirectory(String storageDirectory) { this.storageDirectory = storageDirectory; }
    public Boolean getPurgeEnabled() { return purgeEnabled; }
    public void setPurgeEnabled(Boolean purgeEnabled) { this.purgeEnabled = purgeEnabled; }
    public Boolean getPrimaryProviderConfigured() { return primaryProviderConfigured; }
    public void setPrimaryProviderConfigured(Boolean primaryProviderConfigured) { this.primaryProviderConfigured = primaryProviderConfigured; }
}
