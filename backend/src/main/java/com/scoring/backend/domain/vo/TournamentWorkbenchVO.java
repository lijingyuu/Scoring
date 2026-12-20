package com.scoring.backend.domain.vo;

import java.time.LocalDateTime;
import java.util.List;

/** 管理端白名单。未支持逐分或证据不完整时，相关计数为 null。 */
public record TournamentWorkbenchVO(LocalDateTime serverTime, List<Item> items) {
    public enum Target { OVERVIEW, LIVE, RANKINGS, BRACKET, CHOOSE }
    public enum Phase { GROUP, KNOCKOUT, ROUND_ROBIN, UNKNOWN }
    public enum State { VERIFY, SETTLE, PROMOTE, SCORING, STARTED, CLAIMED, READY, UNKNOWN, FINISHED }

    public record Item(String id, String name, String location, String role, Integer sportType,
                       Integer participantType, Integer teamMatchTemplate, Integer tournamentType,
                       Integer status, Integer favoriteCount, boolean favorite, LocalDateTime createTime,
                       int divisionCount, State state, Target recommendedTarget,
                       String recommendedDivisionId, List<Division> divisions) {}

    public record Division(String divisionId, String name, Integer tournamentType, Phase phase,
                           boolean pointMode, int generatedMatchCount, int finishedMatchCount,
                           Integer scoringCount, Integer claimedCount, Integer verificationCount,
                           Integer pendingSettlementCount, boolean awaitingPromotion,
                           State state, Target recommendedTarget) {}
}
