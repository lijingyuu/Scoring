package com.scoring.backend.domain.vo;

/** 运维用户列表项（契约 B-Users）；openid 只给脱敏值，完整 openid 仅详情返回 */
public class OpsUserListItemVO {

    private String id;
    private String nickname;
    private String username;
    /** 前4…后4，不足 8 位全打码为 **** */
    private String openidMasked;
    private Boolean profileCompleted;
    private Boolean aiImportEnabled;
    /** yyyy-MM-dd HH:mm:ss，null = 长期有效 */
    private String aiImportExpiresAt;
    /** 创建的赛事数 */
    private Long tournamentCount;
    private String createTime;
    private String updateTime;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getNickname() { return nickname; }
    public void setNickname(String nickname) { this.nickname = nickname; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getOpenidMasked() { return openidMasked; }
    public void setOpenidMasked(String openidMasked) { this.openidMasked = openidMasked; }
    public Boolean getProfileCompleted() { return profileCompleted; }
    public void setProfileCompleted(Boolean profileCompleted) { this.profileCompleted = profileCompleted; }
    public Boolean getAiImportEnabled() { return aiImportEnabled; }
    public void setAiImportEnabled(Boolean aiImportEnabled) { this.aiImportEnabled = aiImportEnabled; }
    public String getAiImportExpiresAt() { return aiImportExpiresAt; }
    public void setAiImportExpiresAt(String aiImportExpiresAt) { this.aiImportExpiresAt = aiImportExpiresAt; }
    public Long getTournamentCount() { return tournamentCount; }
    public void setTournamentCount(Long tournamentCount) { this.tournamentCount = tournamentCount; }
    public String getCreateTime() { return createTime; }
    public void setCreateTime(String createTime) { this.createTime = createTime; }
    public String getUpdateTime() { return updateTime; }
    public void setUpdateTime(String updateTime) { this.updateTime = updateTime; }
}
