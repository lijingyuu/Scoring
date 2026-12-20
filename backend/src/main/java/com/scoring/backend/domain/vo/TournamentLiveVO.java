package com.scoring.backend.domain.vo;

import java.time.LocalDateTime;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.scoring.backend.service.match.IdleSessionService.Management;
import java.util.List;

/** Minimal live state for the badminton singles operations board. */
public class TournamentLiveVO {
    private LocalDateTime serverTime;
    private boolean knockoutGenerated;
    private List<Match> matches;
    private List<Fixture> fixtures;
    public LocalDateTime getServerTime() { return serverTime; }
    public void setServerTime(LocalDateTime serverTime) { this.serverTime = serverTime; }
    public boolean isKnockoutGenerated() { return knockoutGenerated; }
    public void setKnockoutGenerated(boolean knockoutGenerated) { this.knockoutGenerated = knockoutGenerated; }
    public List<Match> getMatches() { return matches; }
    public void setMatches(List<Match> matches) { this.matches = matches; }
    public List<Fixture> getFixtures() { return fixtures; }
    public void setFixtures(List<Fixture> fixtures) { this.fixtures = fixtures; }

    public record Fixture(String matchId, Integer stageType, Integer groupNo, Integer roundNum,
                          Integer matchRole, String leftName, String rightName, boolean finished, Integer courtNo) {}

    public static class Match {
        private String matchId;
        private boolean hasScored;
        private boolean matchEnded;
        private boolean locked;
        private String refereeName;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        private Management session;
        public Management getSession() { return session; }
        public void setSession(Management value) { session = value; }
        private Integer currentGameNo;
        private Integer leftScore;
        private Integer rightScore;
        private Integer leftGameWins;
        private Integer rightGameWins;
        private String serveSide;
        private LocalDateTime lastEventAt;
        public String getMatchId() { return matchId; }
        public void setMatchId(String matchId) { this.matchId = matchId; }
        public boolean isHasScored() { return hasScored; }
        public void setHasScored(boolean hasScored) { this.hasScored = hasScored; }
        public boolean isMatchEnded() { return matchEnded; }
        public void setMatchEnded(boolean matchEnded) { this.matchEnded = matchEnded; }
        public boolean isLocked() { return locked; }
        public void setLocked(boolean locked) { this.locked = locked; }
        public String getRefereeName() { return refereeName; }
        public void setRefereeName(String refereeName) { this.refereeName = refereeName; }
        public Integer getCurrentGameNo() { return currentGameNo; }
        public void setCurrentGameNo(Integer currentGameNo) { this.currentGameNo = currentGameNo; }
        public Integer getLeftScore() { return leftScore; }
        public void setLeftScore(Integer leftScore) { this.leftScore = leftScore; }
        public Integer getRightScore() { return rightScore; }
        public void setRightScore(Integer rightScore) { this.rightScore = rightScore; }
        public Integer getLeftGameWins() { return leftGameWins; }
        public void setLeftGameWins(Integer leftGameWins) { this.leftGameWins = leftGameWins; }
        public Integer getRightGameWins() { return rightGameWins; }
        public void setRightGameWins(Integer rightGameWins) { this.rightGameWins = rightGameWins; }
        public String getServeSide() { return serveSide; }
        public void setServeSide(String serveSide) { this.serveSide = serveSide; }
        public LocalDateTime getLastEventAt() { return lastEventAt; }
        public void setLastEventAt(LocalDateTime lastEventAt) { this.lastEventAt = lastEventAt; }
    }
}
