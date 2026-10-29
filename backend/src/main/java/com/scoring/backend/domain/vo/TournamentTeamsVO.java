package com.scoring.backend.domain.vo;

import java.util.List;

public class TournamentTeamsVO {

    private String tournamentId;
    private Integer sportType;
    private Integer participantType;
    private Integer teamMatchTemplate;
    private Boolean creator;
    /** 当前用户是否可编辑队伍（未归档且（创建者或 ADMIN 授权））。前端编辑入口与 team-edit 页面校验统一以此为准。 */
    private Boolean canEdit;
    /** 赛事聚合状态（0 未开始/1 进行中/2 已结束），前端用于个人赛「未开赛才可改名」的门槛展示 */
    private Integer tournamentStatus;
     /** 是否有任何开赛痕迹（记分/执裁锁/完赛/退赛）。个人赛前端据此判断是否可改名。 */
     private Boolean started;
    private List<TeamMatchItemVO> teamMatchItems;
    private List<TeamVO> teams;

    public String getTournamentId() { return tournamentId; }
    public void setTournamentId(String tournamentId) { this.tournamentId = tournamentId; }
    public Integer getSportType() { return sportType; }
    public void setSportType(Integer sportType) { this.sportType = sportType; }
    public Integer getParticipantType() { return participantType; }
    public void setParticipantType(Integer participantType) { this.participantType = participantType; }
    public Integer getTeamMatchTemplate() { return teamMatchTemplate; }
    public void setTeamMatchTemplate(Integer teamMatchTemplate) { this.teamMatchTemplate = teamMatchTemplate; }
    public Boolean getCreator() { return creator; }
    public void setCreator(Boolean creator) { this.creator = creator; }
    public Boolean getCanEdit() { return canEdit; }
    public void setCanEdit(Boolean canEdit) { this.canEdit = canEdit; }
    public Integer getTournamentStatus() { return tournamentStatus; }
    public void setTournamentStatus(Integer tournamentStatus) { this.tournamentStatus = tournamentStatus; }
     public Boolean getStarted() { return started; }
     public void setStarted(Boolean started) { this.started = started; }
    public List<TeamMatchItemVO> getTeamMatchItems() { return teamMatchItems; }
    public void setTeamMatchItems(List<TeamMatchItemVO> teamMatchItems) { this.teamMatchItems = teamMatchItems; }
    public List<TeamVO> getTeams() { return teams; }
    public void setTeams(List<TeamVO> teams) { this.teams = teams; }

    public static class TeamVO {
        private String id;
        private String name;
        private Integer seedRank;
        private Integer memberCount;
        private String captainName;
        private List<MemberVO> members;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public Integer getSeedRank() { return seedRank; }
        public void setSeedRank(Integer seedRank) { this.seedRank = seedRank; }
        public Integer getMemberCount() { return memberCount; }
        public void setMemberCount(Integer memberCount) { this.memberCount = memberCount; }
        public String getCaptainName() { return captainName; }
        public void setCaptainName(String captainName) { this.captainName = captainName; }
        public List<MemberVO> getMembers() { return members; }
        public void setMembers(List<MemberVO> members) { this.members = members; }
    }

    public static class MemberVO {
        private String id;
        private String name;
        private Integer jerseyNumber;
        private Boolean captain;
        private Boolean libero;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public Integer getJerseyNumber() { return jerseyNumber; }
        public void setJerseyNumber(Integer jerseyNumber) { this.jerseyNumber = jerseyNumber; }
        public Boolean getCaptain() { return captain; }
        public void setCaptain(Boolean captain) { this.captain = captain; }
        public Boolean getLibero() { return libero; }
        public void setLibero(Boolean libero) { this.libero = libero; }
    }
}
