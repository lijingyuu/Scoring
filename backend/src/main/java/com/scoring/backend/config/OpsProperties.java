package com.scoring.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 运维后台配置（前缀 app.ops）。密钥 / 引导凭据只走环境变量，prod 由 ProductionStartupChecker 校验密钥 */
@ConfigurationProperties(prefix = "app.ops")
public class OpsProperties {

    private String jwtSecret;
    /** 默认 12 小时 */
    private Long jwtExpireSeconds = 43200L;
    /** 勾选「7 天内记住」时的有效期 */
    private Long rememberExpireSeconds = 604800L;
    /** 表为空时用它创建首个管理员；创建后可从环境变量删除 */
    private String initUsername;
    private String initPassword;
    /** 删除快照目录，prod 建议 /opt/scoring/backups/ops-snapshots */
    private String snapshotDirectory = "./data/ops-snapshots";
    private Integer loginLimitPerMinute = 5;

    public String getJwtSecret() { return jwtSecret; }
    public void setJwtSecret(String jwtSecret) { this.jwtSecret = jwtSecret; }
    public Long getJwtExpireSeconds() { return jwtExpireSeconds; }
    public void setJwtExpireSeconds(Long jwtExpireSeconds) { this.jwtExpireSeconds = jwtExpireSeconds; }
    public Long getRememberExpireSeconds() { return rememberExpireSeconds; }
    public void setRememberExpireSeconds(Long rememberExpireSeconds) { this.rememberExpireSeconds = rememberExpireSeconds; }
    public String getInitUsername() { return initUsername; }
    public void setInitUsername(String initUsername) { this.initUsername = initUsername; }
    public String getInitPassword() { return initPassword; }
    public void setInitPassword(String initPassword) { this.initPassword = initPassword; }
    public String getSnapshotDirectory() { return snapshotDirectory; }
    public void setSnapshotDirectory(String snapshotDirectory) { this.snapshotDirectory = snapshotDirectory; }
    public Integer getLoginLimitPerMinute() { return loginLimitPerMinute; }
    public void setLoginLimitPerMinute(Integer loginLimitPerMinute) { this.loginLimitPerMinute = loginLimitPerMinute; }
}
