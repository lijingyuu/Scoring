package com.scoring.backend.domain.vo;

public class UserProfileVO {

    private String id;
    private String nickname;
    private String avatarUrl;
    private Boolean profileCompleted;

    /** AI 一键建赛使用资格：前端据此展示锁定态；服务端在 POST /tournament-import/jobs 仍会二次校验 */
    private Boolean aiImportEnabled;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    public Boolean getProfileCompleted() {
        return profileCompleted;
    }

    public void setProfileCompleted(Boolean profileCompleted) {
        this.profileCompleted = profileCompleted;
    }

    public Boolean getAiImportEnabled() {
        return aiImportEnabled;
    }

    public void setAiImportEnabled(Boolean aiImportEnabled) {
        this.aiImportEnabled = aiImportEnabled;
    }
}
