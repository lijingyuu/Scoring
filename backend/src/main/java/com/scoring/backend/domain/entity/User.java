package com.scoring.backend.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("app_user")
public class User {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    private String openid;

    private String username;

    @TableField("password_hash")
    private String passwordHash;

    private String nickname;

    @TableField("avatar_url")
    private String avatarUrl;

    @TableField("profile_completed")
    private Boolean profileCompleted;

    /** AI 一键建赛使用资格（V35）；列默认 0，即全员默认无资格，判定见 AiImportAccessService */
    @TableField("ai_import_enabled")
    private Boolean aiImportEnabled;

    /** V36：资格元数据；到期判定在 AiImportAccessService，NULL = 长期 */
    @TableField("ai_import_granted_at")
    private LocalDateTime aiImportGrantedAt;

    @TableField("ai_import_expires_at")
    private LocalDateTime aiImportExpiresAt;

    @TableField("ai_import_note")
    private String aiImportNote;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getOpenid() { return openid; }
    public void setOpenid(String openid) { this.openid = openid; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getNickname() { return nickname; }
    public void setNickname(String nickname) { this.nickname = nickname; }
    public String getAvatarUrl() { return avatarUrl; }
    public void setAvatarUrl(String avatarUrl) { this.avatarUrl = avatarUrl; }
    public Boolean getProfileCompleted() { return profileCompleted; }
    public void setProfileCompleted(Boolean profileCompleted) { this.profileCompleted = profileCompleted; }
    public Boolean getAiImportEnabled() { return aiImportEnabled; }
    public void setAiImportEnabled(Boolean aiImportEnabled) { this.aiImportEnabled = aiImportEnabled; }
    public LocalDateTime getAiImportGrantedAt() { return aiImportGrantedAt; }
    public void setAiImportGrantedAt(LocalDateTime aiImportGrantedAt) { this.aiImportGrantedAt = aiImportGrantedAt; }
    public LocalDateTime getAiImportExpiresAt() { return aiImportExpiresAt; }
    public void setAiImportExpiresAt(LocalDateTime aiImportExpiresAt) { this.aiImportExpiresAt = aiImportExpiresAt; }
    public String getAiImportNote() { return aiImportNote; }
    public void setAiImportNote(String aiImportNote) { this.aiImportNote = aiImportNote; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
}
