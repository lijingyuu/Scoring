package com.scoring.backend.service.tournament;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.common.ForbiddenException;
import com.scoring.backend.domain.entity.*;
import com.scoring.backend.domain.vo.TournamentDisplayVO.State;
import com.scoring.backend.domain.vo.TournamentLiveVO;
import com.scoring.backend.mapper.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TournamentDisplayServiceTest {
    private final TournamentAccessGuard access = mock(TournamentAccessGuard.class);
    private final TournamentDivisionMapper divisions = mock(TournamentDivisionMapper.class);
    private final MatchRecordMapper matches = mock(MatchRecordMapper.class);
    private final PlayerMapper players = mock(PlayerMapper.class);
    private final TournamentLiveService live = mock(TournamentLiveService.class);
    private final TournamentRankingService ranking = mock(TournamentRankingService.class);
    private final TournamentDisplayService service = new TournamentDisplayService(access, divisions, matches,
            players, live, ranking, new ObjectMapper());
    private final TournamentDivision division = new TournamentDivision();
    private final MatchRecord match = new MatchRecord();
    private final TournamentLiveVO.Match score = new TournamentLiveVO.Match();

    @BeforeEach
    void setup() {
        var t = new Tournament();
        t.setSportType(0);
        t.setParticipantType(0);
        when(access.requireTournament("t")).thenReturn(t);
        division.setTournamentId("t");
        division.setTournamentType(0);
        division.setParticipantType(0);
        division.setEntryPlayerCount(1);
        when(divisions.selectById("d")).thenReturn(division);
        match.setId("internal");
        match.setLeftPlayerId("l");
        match.setRightPlayerId("r");
        match.setRoundNum(1);
        match.setStageType(1);
        match.setStatus(0);
        match.setCourtNo(12);
        var left = new Player();
        left.setId("l");
        left.setName("示例 13800000000");
        when(players.selectList(any(QueryWrapper.class))).thenReturn(List.of(left));
        when(matches.selectList(any(QueryWrapper.class))).thenReturn(List.of(match));
        score.setMatchId(match.getId());
        score.setRefereeName("private");
        score.setServeSide("private");
        when(live.summarize(List.of(match), false)).thenReturn(List.of(score));
    }

    @Test
    void refusesMismatchedDivisionBeforeReadingFixtures() {
        division.setTournamentId("other");
        assertThrows(ForbiddenException.class, () -> service.get("u","t","d"));
        verifyNoInteractions(live, ranking);
        verify(matches, never()).selectList(any(QueryWrapper.class));
    }

    @Test
    void suppressesSetupScoresAndExcludesMetadata() {
        score.setLeftScore(0);
        score.setRightScore(0);
        score.setLocked(true);
        var ready = service.get("u","t","d").matches().get(0);
        assertEquals(State.READY,ready.state());
        assertNull(ready.leftScore());
        assertEquals("示例 ***",ready.leftName());
        assertFalse(ready.toString().contains("private"));
        assertFalse(ready.toString().contains("internal"));
        score.setHasScored(true);
        var undo = service.get("u","t","d").matches().get(0);
        assertEquals(State.LIVE,undo.state());
        assertEquals(0,undo.leftScore());
        assertNull(undo.serveSide());
        score.setLocked(false);
        assertEquals(State.BREAK, service.get("u","t","d").matches().get(0).state());
        score.setMatchEnded(true);
        var pending = service.get("u","t","d");
        assertEquals(State.PENDING,pending.matches().get(0).state());
        assertEquals(0,pending.progress().finished());
    }

    @Test
    void onlyReturnsOfficialGamesAndSkipsByes() {
        var bye = new MatchRecord();
        bye.setStatus(2);
        match.setStatus(2);
        match.setWinnerId("r");
        match.setLeftGameWins(0);
        match.setRightGameWins(2);
        match.setGameScores("[{\"leftScore\":14,\"rightScore\":21,\"secret\":true}]");
        when(matches.selectList(any(QueryWrapper.class))).thenReturn(List.of(bye,match));
        var result = service.get("u","t","d");
        assertEquals(1,result.progress().total());
        assertEquals(1,result.progress().finished());
        var row = result.matches().get(0);
        assertEquals("right",row.winnerSide());
        assertEquals(21,row.games().get(0).right());
        assertFalse(row.toString().contains("secret"));
        verifyNoInteractions(live);
    }

    @Test
    void leaguesAndUnsupportedFormatsNeverInventLiveData() {
        division.setTournamentType(2);
        division.setKnockoutGenerated(true);
        for (Integer size : new Integer[]{2, null}) {
            division.setEntryPlayerCount(size);
            var data = service.get("u","t","d");
            assertFalse(data.pointMode());
            assertEquals("LEAGUE",data.stage());
            assertEquals("第 1 轮",data.matches().get(0).roundLabel());
            assertEquals(12,data.matches().get(0).courtNo());
            assertNull(data.matches().get(0).leftScore());
        }
        verifyNoInteractions(live);
    }
}
