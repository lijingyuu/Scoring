package com.scoring.backend.domain.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDateTime;
import java.util.List;

/** Projection boundary. Never serialize entities, event payloads or management DTOs here. */
public record TournamentDisplayVO(String tournamentName, String divisionName, Integer tournamentType,
                                  boolean pointMode, String stage, LocalDateTime serverTime,
                                  Progress progress, List<Fixture> matches, List<Standing> standings) {
    public record Progress(int finished, int total) {}
    public record Standing(Integer groupNo, String name, String rank, boolean qualified) {}
    public record Game(int left, int right) {}
    public enum State { UPCOMING, READY, LIVE, BREAK, PENDING, FINISHED, RETIRED }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Fixture(String displayKey, Integer groupNo, Integer roundNum, String roundLabel, Integer courtNo,
                          String leftName, String rightName, State state, Integer currentGameNo,
                          Integer leftScore, Integer rightScore, Integer leftGameWins, Integer rightGameWins,
                          String serveSide, String winnerSide, List<Game> games) {}
}
