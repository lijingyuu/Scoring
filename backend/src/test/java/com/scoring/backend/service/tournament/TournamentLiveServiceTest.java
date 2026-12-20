package com.scoring.backend.service.tournament;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.domain.entity.*;
import com.scoring.backend.mapper.*;
import com.scoring.backend.service.match.MatchLockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TournamentLiveServiceTest {
    private final TournamentAccessGuard access = mock(TournamentAccessGuard.class);
    private final TournamentDivisionMapper divisions = mock(TournamentDivisionMapper.class);
    private final MatchRecordMapper matches = mock(MatchRecordMapper.class);
    private final MatchEventMapper events = mock(MatchEventMapper.class);
    private final PlayerMapper players = mock(PlayerMapper.class);
    private final UserMapper users = mock(UserMapper.class);
    private final MatchLockService locks = mock(MatchLockService.class);
    private final TournamentLiveService service = new TournamentLiveService(
            access, divisions, matches, events, players, users, new ObjectMapper(), locks);
    private final TournamentDivision division = new TournamentDivision();

    @BeforeEach
    void setUp() {
        Tournament tournament = new Tournament();
        tournament.setId("t");
        tournament.setSportType(0);
        tournament.setParticipantType(0);
        when(access.requireTournament("t")).thenReturn(tournament);
        division.setId("d");
        division.setTournamentId("t");
        division.setParticipantType(0);
        division.setEntryPlayerCount(1);
        when(divisions.selectById("d")).thenReturn(division);
    }

    @Test
    void keepsScoreHistoryAfterUndoToZero() {
        when(matches.selectList(any(QueryWrapper.class))).thenReturn(List.of(match("a")));
        MatchEvent score = event("a", 1, "score_snapshot", "score", "{\"leftScore\":1}");
        MatchEvent undo = event("a", 2, "score_snapshot", "undo",
                "{\"currentGameNo\":1,\"leftScore\":0,\"rightScore\":0,\"serveSide\":\"left\"}");
        when(events.selectLatestByMatchIds(List.of("a"))).thenReturn(List.of(undo));
        when(events.selectList(any(QueryWrapper.class))).thenReturn(List.of(score, undo));

        var row = service.get("creator", "t", "d").getMatches().get(0);
        assertTrue(row.isHasScored());
        assertFalse(row.isLocked());
        assertEquals(0, row.getLeftScore());
        assertEquals("left", row.getServeSide());
        verify(events, times(1)).selectList(any(QueryWrapper.class));
        verifyNoInteractions(users);
    }

    @Test
    void separatesSetupRetirementAndScoringWithoutReadingHistoryPerMatch() {
        when(matches.selectList(any(QueryWrapper.class))).thenReturn(List.of(match("a"), match("b"), match("c")));
        when(events.selectLatestByMatchIds(List.of("a", "b", "c"))).thenReturn(List.of(
                event("a", 1, "side_switch", "manual", "{}"),
                event("b", 1, "score_snapshot", "retire", "{\"matchEnded\":true}"),
                event("c", 13, "score_snapshot", "score", "{\"leftScore\":8,\"rightScore\":5,\"sidesSwapped\":true}")));

        var rows = service.get("creator", "t", "d").getMatches();
        assertEquals(2, rows.size());
        assertEquals("b", rows.get(0).getMatchId());
        assertTrue(rows.get(0).isMatchEnded());
        assertFalse(rows.get(0).isHasScored());
        assertEquals(8, rows.get(1).getLeftScore());
        assertTrue(rows.get(1).isHasScored());
        verify(events, never()).selectList(any(QueryWrapper.class));
    }

    @Test
    void excludesByesAndUnresolvedFixturesFromPlayedCount() {
        MatchRecord bye = match("bye");
        bye.setStatus(2);
        bye.setRightPlayerId(null);
        MatchRecord future = match("future");
        future.setLeftPlayerId("");
        MatchRecord done = match("done");
        done.setStatus(2);
        division.setKnockoutGenerated(true);
        when(matches.selectList(any(QueryWrapper.class))).thenReturn(List.of(bye, future, done));

        var result = service.get("creator", "t", "d");
        assertTrue(result.isKnockoutGenerated());
        assertEquals(2, result.getFixtures().size());
        assertFalse(result.getFixtures().get(0).finished());
        assertTrue(result.getFixtures().get(1).finished());
        assertEquals("done", result.getFixtures().get(1).matchId());
        assertTrue(result.getMatches().isEmpty());
        verifyNoInteractions(events, users);
    }

    @Test
    void rejectsDoublesBeforeReadingMatchData() {
        division.setEntryPlayerCount(2);
        assertThrows(IllegalArgumentException.class, () -> service.get("creator", "t", "d"));
        verifyNoInteractions(matches, events, users);
    }

    private MatchRecord match(String id) {
        MatchRecord match = new MatchRecord();
        match.setId(id);
        match.setStatus(1);
        match.setLeftPlayerId("l");
        match.setRightPlayerId("r");
        return match;
    }

    private MatchEvent event(String id, int seq, String type, String reason, String runtime) {
        MatchEvent event = new MatchEvent();
        event.setMatchId(id);
        event.setEventSeq(seq);
        event.setEventType(type);
        event.setPayloadJson("{\"reason\":\"" + reason + "\",\"runtime\":" + runtime + "}");
        return event;
    }
}
