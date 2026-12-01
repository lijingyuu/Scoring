package com.scoring.backend.domain.vo;

import java.util.List;

/** 运维用户详情：列表项全部字段 + 完整 openid / 资格元数据 / 各类计数 / 最近赛事（契约 B-Users） */
public class OpsUserDetailVO extends OpsUserListItemVO {

    /** 完整 openid（仅详情） */
    private String openid;
    private String avatarUrl;
    private String aiImportGrantedAt;
    private String aiImportNote;
    private Long favoriteCount;
    private Long refereeGrantCount;
    private Long aiJobCount;
    private Long aiDraftCount;
    /** 按 createTime 倒序最多 10 条 */
    private List<RecentTournamentVO> recentTournaments;

    public static class RecentTournamentVO {

        private String id;
        private String name;
        private Integer status;
        private Boolean archived;
        private String createTime;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public Integer getStatus() { return status; }
        public void setStatus(Integer status) { this.status = status; }
        public Boolean getArchived() { return archived; }
        public void setArchived(Boolean archived) { this.archived = archived; }
        public String getCreateTime() { return createTime; }
        public void setCreateTime(String createTime) { this.createTime = createTime; }
    }

    public String getOpenid() { return openid; }
    public void setOpenid(String openid) { this.openid = openid; }
    public String getAvatarUrl() { return avatarUrl; }
    public void setAvatarUrl(String avatarUrl) { this.avatarUrl = avatarUrl; }
    public String getAiImportGrantedAt() { return aiImportGrantedAt; }
    public void setAiImportGrantedAt(String aiImportGrantedAt) { this.aiImportGrantedAt = aiImportGrantedAt; }
    public String getAiImportNote() { return aiImportNote; }
    public void setAiImportNote(String aiImportNote) { this.aiImportNote = aiImportNote; }
    public Long getFavoriteCount() { return favoriteCount; }
    public void setFavoriteCount(Long favoriteCount) { this.favoriteCount = favoriteCount; }
    public Long getRefereeGrantCount() { return refereeGrantCount; }
    public void setRefereeGrantCount(Long refereeGrantCount) { this.refereeGrantCount = refereeGrantCount; }
    public Long getAiJobCount() { return aiJobCount; }
    public void setAiJobCount(Long aiJobCount) { this.aiJobCount = aiJobCount; }
    public Long getAiDraftCount() { return aiDraftCount; }
    public void setAiDraftCount(Long aiDraftCount) { this.aiDraftCount = aiDraftCount; }
    public List<RecentTournamentVO> getRecentTournaments() { return recentTournaments; }
    public void setRecentTournaments(List<RecentTournamentVO> recentTournaments) { this.recentTournaments = recentTournaments; }
}
