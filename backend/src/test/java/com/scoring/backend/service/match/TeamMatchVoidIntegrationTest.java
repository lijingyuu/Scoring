package com.scoring.backend.service.match;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.TeamMatchItem;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.TournamentTeamMemberMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 团体赛子项作废（双方退赛，winner_side="void"）+ 父场打平后台指定胜方 集成测试。
 * 覆盖：打平挂起 → decide、作废后自动结算、自动路径打平不回滚、非法入参 400/403/409。
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:team_match_void_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret"
})
class TeamMatchVoidIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TournamentMapper tournamentMapper;

    @Autowired
    private TournamentDivisionMapper tournamentDivisionMapper;

    @Autowired
    private MatchRecordMapper matchRecordMapper;

    @Autowired
    private TeamMatchItemMapper teamMatchItemMapper;

    @Autowired
    private TournamentTeamMemberMapper tournamentTeamMemberMapper;

    @Autowired
    private PlayerMapper playerMapper;

    @Autowired
    private TournamentRefereeGrantMapper tournamentRefereeGrantMapper;

    @Autowired
    private UserMapper userMapper;

    @MockBean
    private AuthService authService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(ArgumentMatchers.anyString())).thenReturn("user-1");
        tournamentRefereeGrantMapper.delete(new QueryWrapper<>());
        teamMatchItemMapper.delete(new QueryWrapper<>());
        matchRecordMapper.delete(new QueryWrapper<>());
        tournamentTeamMemberMapper.delete(new QueryWrapper<>());
        playerMapper.delete(new QueryWrapper<>());
        tournamentMapper.delete(new QueryWrapper<>());
        tournamentDivisionMapper.delete(new QueryWrapper<>());
        userMapper.delete(new QueryWrapper<>());
        userMapper.insert(buildUser("user-1"));
    }

    @Test
    void voidItemToTie_parentSuspendedThenDecideFillsKnockoutSlot() throws Exception {
        String tournamentId = createAndGetId(fourTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, true);
        assertNotNull(parent.getNextMatchId(), "4 队签表半决赛应有下一场（决赛）");

        // 前 4 项打成 2:2
        finishTeamItem(parent.getId(), "MS", "left");
        finishTeamItem(parent.getId(), "WS", "right");
        finishTeamItem(parent.getId(), "MD", "left");
        finishTeamItem(parent.getId(), "WD", "right");

        // 第 5 项双方退赛 → 打平挂起
        String childMatchId = startTeamItem(parent.getId(), "XD");
        mockMvc.perform(put("/api/v1/matches/{id}/void", childMatchId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方均弃权退赛\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.parentMatchId").value(parent.getId()))
                .andExpect(jsonPath("$.data.parentSettled").value(false))
                .andExpect(jsonPath("$.data.tie").value(true))
                .andExpect(jsonPath("$.data.scoreDisplay").value((String) null));

        MatchRecord parentAfterVoid = matchRecordMapper.selectById(parent.getId());
        assertEquals(0, parentAfterVoid.getStatus(), "打平挂起后父场应仍未完赛");
        assertNull(parentAfterVoid.getWinnerId());

        // 子场作废态：小程序 2.4.4 读取的字段（winnerSide 非空、childScoreDisplay 直显文本）
        MatchRecord child = matchRecordMapper.selectById(childMatchId);
        assertEquals(2, child.getStatus());
        assertNull(child.getWinnerId());
        assertEquals(0, child.getLeftGameWins());
        assertEquals(0, child.getRightGameWins());
        assertEquals("双方退赛", child.getScoreDisplay());
        assertEquals("both", child.getRetiredSide());
        mockMvc.perform(get("/api/v1/matches/{id}/team-lineup", parent.getId())
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[4].status").value(2))
                .andExpect(jsonPath("$.data.items[4].winnerSide").value("void"))
                .andExpect(jsonPath("$.data.items[4].childScoreDisplay").value("双方退赛"));

        // 后台指定 left 为胜方
        mockMvc.perform(put("/api/v1/matches/{id}/team-match/decide", parent.getId())
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\"left\",\"reason\":\"评审裁定 left 队晋级\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.winnerId").value(parent.getLeftPlayerId()))
                .andExpect(jsonPath("$.data.scoreDisplay").value("2:2（后台判定）"));

        MatchRecord settled = matchRecordMapper.selectById(parent.getId());
        assertEquals(2, settled.getStatus());
        assertEquals(parent.getLeftPlayerId(), settled.getWinnerId());
        assertEquals(2, settled.getLeftGameWins());
        assertEquals(2, settled.getRightGameWins());
        assertEquals("2:2（后台判定）", settled.getScoreDisplay());

        // 淘汰赛下一场槽位被填入
        MatchRecord finalMatch = matchRecordMapper.selectById(parent.getNextMatchId());
        assertNotNull(finalMatch);
        if ("left".equals(parent.getNextMatchSlot())) {
            assertEquals(parent.getLeftPlayerId(), finalMatch.getLeftPlayerId());
        } else {
            assertEquals(parent.getLeftPlayerId(), finalMatch.getRightPlayerId());
        }
    }

    @Test
    void voidItemWithDecidedMajority_parentSettlesAutomatically() throws Exception {
        String tournamentId = createAndGetId(twoTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, false);

        // 2:1 加一个作废项，尚未过半。最后一项作废后才按已完成的比分结算。
        finishTeamItem(parent.getId(), "MS", "left");
        finishTeamItem(parent.getId(), "WS", "left");
        mockMvc.perform(put("/api/v1/matches/{id}/void", startTeamItem(parent.getId(), "MD"))
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方退赛\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parentSettled").value(false));
        finishTeamItem(parent.getId(), "WD", "right");

        // 第 5 项作废 → 5 项全部已处理，2:1 立即自动结算
        String childMatchId = startTeamItem(parent.getId(), "XD");
        mockMvc.perform(put("/api/v1/matches/{id}/void", childMatchId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方均弃权退赛\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parentSettled").value(true))
                .andExpect(jsonPath("$.data.tie").value(false))
                .andExpect(jsonPath("$.data.scoreDisplay").value("2:1"));

        MatchRecord settled = matchRecordMapper.selectById(parent.getId());
        assertEquals(2, settled.getStatus());
        assertEquals("2:1", settled.getScoreDisplay());
        assertEquals(parent.getLeftPlayerId(), settled.getWinnerId());
    }

    @Test
    void voidItemFirst_thenNormalFinishesStillAutoSettleParent() throws Exception {
        String tournamentId = createAndGetId(twoTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, false);

        // 先作废第 5 项（此刻父场未结算）
        String voidedChildId = startTeamItem(parent.getId(), "XD");
        mockMvc.perform(put("/api/v1/matches/{id}/void", voidedChildId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方均弃权退赛\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parentSettled").value(false));

        MatchRecord parentAfterVoid = matchRecordMapper.selectById(parent.getId());
        assertEquals(0, parentAfterVoid.getStatus());

        // 其余 4 项走现有 finish 正常完赛 → 父场自动结算（自动路径未受影响）
        finishTeamItem(parent.getId(), "MS", "left");
        finishTeamItem(parent.getId(), "WS", "left");
        finishTeamItem(parent.getId(), "MD", "right");
        finishTeamItem(parent.getId(), "WD", "left");

        MatchRecord settled = matchRecordMapper.selectById(parent.getId());
        assertEquals(2, settled.getStatus(), "作废 1 项后其余子项正常完赛应仍自动结算父场");
        assertEquals("3:1", settled.getScoreDisplay());
        assertEquals(parent.getLeftPlayerId(), settled.getWinnerId());
    }

    @Test
    void autoPathTie_doesNotRollbackChildFinish_explicitSettleReturns409() throws Exception {
        String tournamentId = createAndGetId(twoTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, false);

        // 先作废 1 项
        String voidedChildId = startTeamItem(parent.getId(), "XD");
        mockMvc.perform(put("/api/v1/matches/{id}/void", voidedChildId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方均弃权退赛\"}"))
                .andExpect(status().isOk());

        // 剩余 4 项打成 2:2：最后一项完赛触发自动结算遇打平 → 只告警挂起，子场完赛不得回滚
        finishTeamItem(parent.getId(), "MS", "left");
        finishTeamItem(parent.getId(), "WS", "right");
        finishTeamItem(parent.getId(), "MD", "right");
        finishTeamItem(parent.getId(), "WD", "left");

        TeamMatchItem lastChild = teamMatchItemMapper.selectOne(new QueryWrapper<TeamMatchItem>()
                .eq("match_id", parent.getId())
                .eq("item_code", "WD"));
        MatchRecord lastChildMatch = matchRecordMapper.selectById(lastChild.getChildMatchId());
        assertEquals(2, lastChildMatch.getStatus(), "自动路径打平不应回滚子场完赛");
        assertNotNull(lastChildMatch.getWinnerId());
        assertEquals("left", lastChild.getWinnerSide());

        MatchRecord parentAfterTie = matchRecordMapper.selectById(parent.getId());
        assertEquals(0, parentAfterTie.getStatus(), "打平后父场应保持未完赛");
        assertNull(parentAfterTie.getWinnerId());

        // 显式结算 → 409 可读文案
        mockMvc.perform(put("/api/v1/matches/{id}/team-match/settle", parent.getId())
                        .header("Authorization", "Bearer test-token")
                        .with(withLock(parent.getId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("子项作废导致双方胜项数打平（2:2），请在后台指定父场胜方"));
    }

    @Test
    void voidRejections_nonTeamChild_finishedChild_finishedParent() throws Exception {
        String tournamentId = createAndGetId(twoTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, false);

        // 1) 对非团体赛子场（父场本身）→ 400
        mockMvc.perform(put("/api/v1/matches/{id}/void", parent.getId())
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"测试\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 2) 已正常打完（有局分）的子场 → 400
        finishTeamItem(parent.getId(), "MS", "left");
        TeamMatchItem msItem = teamMatchItemMapper.selectOne(new QueryWrapper<TeamMatchItem>()
                .eq("match_id", parent.getId())
                .eq("item_code", "MS"));
        mockMvc.perform(put("/api/v1/matches/{id}/void", msItem.getChildMatchId())
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"测试\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 3) 父场已完赛 → 409：3 胜后显式结算父场，再作废已完赛子场
        finishTeamItem(parent.getId(), "WS", "left");
        finishTeamItem(parent.getId(), "MD", "left");
        mockMvc.perform(put("/api/v1/matches/{id}/team-match/settle", parent.getId())
                        .header("Authorization", "Bearer test-token")
                        .with(withLock(parent.getId())))
                .andExpect(status().isOk());
        assertEquals(2, matchRecordMapper.selectById(parent.getId()).getStatus());

        mockMvc.perform(put("/api/v1/matches/{id}/void", msItem.getChildMatchId())
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"测试\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("父场已完赛，请先重开父场"));
    }

    @Test
    void voidAndDecide_requireCreatorOrAuthorizedReferee() throws Exception {
        String tournamentId = createAndGetId(twoTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, false);
        String childMatchId = startTeamItem(parent.getId(), "MS");

        when(authService.verifyToken("token-user-2")).thenReturn("user-2");

        // 非创建者/未授权裁判 → 403
        mockMvc.perform(put("/api/v1/matches/{id}/void", childMatchId)
                        .header("Authorization", "Bearer token-user-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"越权测试\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        mockMvc.perform(put("/api/v1/matches/{id}/team-match/decide", parent.getId())
                        .header("Authorization", "Bearer token-user-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\"left\",\"reason\":\"越权测试\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // 授权裁判（SCORER）可对未完赛父场操作（先清掉 user-1 start 时残留的父场活动锁，避免命中「他人执裁中」409）
        matchRecordMapper.update(null, new LambdaUpdateWrapper<MatchRecord>()
                .eq(MatchRecord::getId, parent.getId())
                .set(MatchRecord::getLockedByUserId, null)
                .set(MatchRecord::getLockToken, null)
                .set(MatchRecord::getLockExpireTime, null));
        TournamentRefereeGrant grant = new TournamentRefereeGrant();
        grant.setTournamentId(tournamentId);
        grant.setUserId("user-2");
        tournamentRefereeGrantMapper.insert(grant);

        mockMvc.perform(put("/api/v1/matches/{id}/void", childMatchId)
                        .header("Authorization", "Bearer token-user-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方均弃权退赛\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void decideRejections_notTieOrAlreadySettled() throws Exception {
        String tournamentId = createAndGetId(twoTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, false);

        // 3:0 自动结算后不能再作废预先打开的子场，也不能手动指定胜者。
        String childMatchId = startTeamItem(parent.getId(), "XD");
        finishTeamItem(parent.getId(), "MS", "left");
        finishTeamItem(parent.getId(), "WS", "left");
        finishTeamItem(parent.getId(), "MD", "left");
        assertEquals("3:0", matchRecordMapper.selectById(parent.getId()).getScoreDisplay());
        mockMvc.perform(put("/api/v1/matches/{id}/void", childMatchId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方均弃权退赛\"}"))
                .andExpect(status().isConflict());

        mockMvc.perform(put("/api/v1/matches/{id}/team-match/decide", parent.getId())
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\"left\",\"reason\":\"多余判定\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));

        // 非打平且未结算（子项未全部处理）→ 409
        String tournamentId2 = createAndGetId(twoTeamBody());
        MatchRecord parent2 = setupParentWithLineup(tournamentId2, false);
        finishTeamItem(parent2.getId(), "MS", "left");
        finishTeamItem(parent2.getId(), "WS", "left");

        mockMvc.perform(put("/api/v1/matches/{id}/team-match/decide", parent2.getId())
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\"left\",\"reason\":\"提前判定\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("仍有未处理子项，无法指定父场胜方"));

        // 已处理但非打平（此处无法构造未结算的非打平终局：子项全处理且非打平会自动结算，
        // 由上一段覆盖）——参数非法兜底：winnerSide 非法 → 400
        mockMvc.perform(put("/api/v1/matches/{id}/team-match/decide", parent2.getId())
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\"both\",\"reason\":\"非法参数\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void voidByCode_unstartedItem_createsVoidChildMatchAndSettlesParent() throws Exception {
        String tournamentId = createAndGetId(twoTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, false);

        // 2:1 加一个作废项，尚未过半。最后一项作废后才按已完成的比分结算。
        finishTeamItem(parent.getId(), "MS", "left");
        finishTeamItem(parent.getId(), "WS", "left");
        mockMvc.perform(put("/api/v1/matches/{id}/void", startTeamItem(parent.getId(), "MD"))
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方退赛\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parentSettled").value(false));
        finishTeamItem(parent.getId(), "WD", "right");

        TeamMatchItem xdBefore = teamMatchItemMapper.selectOne(new QueryWrapper<TeamMatchItem>()
                .eq("match_id", parent.getId())
                .eq("item_code", "XD"));
        assertNull(xdBefore.getChildMatchId(), "未开始子项不应有子场");

        // 子项级作废：未开始的子项也可作废，后端创建作废态子场
        mockMvc.perform(put("/api/v1/matches/{id}/team-items/{itemCode}/void", parent.getId(), "XD")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方均弃权退赛\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.parentMatchId").value(parent.getId()))
                .andExpect(jsonPath("$.data.parentSettled").value(true))
                .andExpect(jsonPath("$.data.tie").value(false))
                .andExpect(jsonPath("$.data.scoreDisplay").value("2:1"));

        // 子项：作废态且子场被创建
        TeamMatchItem xdItem = teamMatchItemMapper.selectOne(new QueryWrapper<TeamMatchItem>()
                .eq("match_id", parent.getId())
                .eq("item_code", "XD"));
        assertEquals("void", xdItem.getWinnerSide());
        assertEquals(2, xdItem.getStatus());
        assertNotNull(xdItem.getChildMatchId());

        // 子场：被创建且直接为作废态（与既有子场级端点写入形状一致）
        MatchRecord child = matchRecordMapper.selectById(xdItem.getChildMatchId());
        assertEquals(2, child.getStatus());
        assertNull(child.getWinnerId());
        assertEquals(0, child.getLeftGameWins());
        assertEquals(0, child.getRightGameWins());
        assertNull(child.getGameScores());
        assertEquals("双方退赛", child.getScoreDisplay());
        assertEquals("both", child.getRetiredSide());
        assertEquals(parent.getLeftPlayerId(), child.getLeftPlayerId());
        assertEquals(parent.getRightPlayerId(), child.getRightPlayerId());

        // 父场：2:1 自动结算
        MatchRecord settled = matchRecordMapper.selectById(parent.getId());
        assertEquals(2, settled.getStatus());
        assertEquals("2:1", settled.getScoreDisplay());
        assertEquals(parent.getLeftPlayerId(), settled.getWinnerId());

        // 小程序 2.4.4 只读面：team-lineup 直显「双方退赛」
        mockMvc.perform(get("/api/v1/matches/{id}/team-lineup", parent.getId())
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[4].status").value(2))
                .andExpect(jsonPath("$.data.items[4].winnerSide").value("void"))
                .andExpect(jsonPath("$.data.items[4].childScoreDisplay").value("双方退赛"));
    }

    @Test
    void voidByCode_unstartedItemTie_parentSuspendedThenDecide() throws Exception {
        String tournamentId = createAndGetId(fourTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, true);

        // 前 4 项打成 2:2，第 5 项从未开始
        finishTeamItem(parent.getId(), "MS", "left");
        finishTeamItem(parent.getId(), "WS", "right");
        finishTeamItem(parent.getId(), "MD", "left");
        finishTeamItem(parent.getId(), "WD", "right");

        // 未开始子项作废 → 打平挂起
        mockMvc.perform(put("/api/v1/matches/{id}/team-items/{itemCode}/void", parent.getId(), "XD")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方均弃权退赛\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.parentSettled").value(false))
                .andExpect(jsonPath("$.data.tie").value(true))
                .andExpect(jsonPath("$.data.scoreDisplay").value((String) null));

        MatchRecord parentAfterVoid = matchRecordMapper.selectById(parent.getId());
        assertEquals(0, parentAfterVoid.getStatus(), "打平挂起后父场应仍未完赛");
        assertNull(parentAfterVoid.getWinnerId());

        // 后台指定胜方正常可用
        mockMvc.perform(put("/api/v1/matches/{id}/team-match/decide", parent.getId())
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\"left\",\"reason\":\"评审裁定 left 队晋级\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.scoreDisplay").value("2:2（后台判定）"));

        MatchRecord settled = matchRecordMapper.selectById(parent.getId());
        assertEquals(2, settled.getStatus());
        assertEquals(parent.getLeftPlayerId(), settled.getWinnerId());
    }

    @Test
    void voidByCode_rejections_hasResult_unknownCode_doubleVoid() throws Exception {
        String tournamentId = createAndGetId(twoTeamBody());
        MatchRecord parent = setupParentWithLineup(tournamentId, false);

        // 1) 已有结果的子项（正常完赛，winnerSide=left）→ 400
        finishTeamItem(parent.getId(), "MS", "left");
        mockMvc.perform(put("/api/v1/matches/{id}/team-items/{itemCode}/void", parent.getId(), "MS")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"测试\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 2) 不存在的 itemCode → 400
        mockMvc.perform(put("/api/v1/matches/{id}/team-items/{itemCode}/void", parent.getId(), "NOPE")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"测试\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 3) 重复作废同一子项（winner_side=void 亦算已有结果）→ 400
        mockMvc.perform(put("/api/v1/matches/{id}/team-items/{itemCode}/void", parent.getId(), "XD")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"双方均弃权退赛\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/matches/{id}/team-items/{itemCode}/void", parent.getId(), "XD")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"再次作废\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    // ==== 布阵/子项流程辅助（seed 方式对齐 BadmintonTeamTournamentIntegrationTest）====

    private String startTeamItem(String parentMatchId, String itemCode) throws Exception {
        String response = mockMvc.perform(put("/api/v1/matches/{id}/team-items/{itemCode}/start", parentMatchId, itemCode)
                        .header("Authorization", "Bearer test-token")
                        .with(withLock(parentMatchId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String childMatchId = objectMapper.readTree(response).path("data").path("childMatchId").asText();
        assertFalse(StrUtil.isBlank(childMatchId));
        return childMatchId;
    }

    private void finishTeamItem(String parentMatchId, String itemCode, String winnerSide) throws Exception {
        String childMatchId = startTeamItem(parentMatchId, itemCode);
        int leftWins = "left".equals(winnerSide) ? 2 : 0;
        int rightWins = "right".equals(winnerSide) ? 2 : 0;
        int firstLeft = "left".equals(winnerSide) ? 21 : 10;
        int firstRight = "left".equals(winnerSide) ? 10 : 21;
        int secondLeft = "left".equals(winnerSide) ? 21 : 12;
        int secondRight = "left".equals(winnerSide) ? 12 : 21;

        mockMvc.perform(put("/api/v1/matches/{id}/finish", childMatchId)
                        .header("Authorization", "Bearer test-token")
                        .with(withLock(childMatchId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "winnerSide": "%s",
                                  "leftScore": 0,
                                  "rightScore": 0,
                                  "leftGameWins": %d,
                                  "rightGameWins": %d,
                                  "gameScores": [
                                    {"gameNo": 1, "leftScore": %d, "rightScore": %d, "winnerSide": "%s"},
                                    {"gameNo": 2, "leftScore": %d, "rightScore": %d, "winnerSide": "%s"}
                                  ]
                                }
                                """.formatted(winnerSide, leftWins, rightWins,
                                firstLeft, firstRight, winnerSide, secondLeft, secondRight, winnerSide)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    /** 保存苏杯 5 项布阵并返回父场行 */
    private MatchRecord setupParentWithLineup(String tournamentId, boolean requireNextMatch) throws Exception {
        List<MatchRecord> firstRound = matchRecordMapper.selectList(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", tournamentId)
                .eq("round_num", 1)
                .orderByAsc("match_index"));
        assertFalse(firstRound.isEmpty());
        MatchRecord parent = firstRound.get(0);
        if (requireNextMatch) {
            assertNotNull(parent.getNextMatchId());
        }
        TournamentTeamMember leftCaptain = memberByCaptain(tournamentId, parent.getLeftPlayerId(), true);
        TournamentTeamMember leftRegular = memberByCaptain(tournamentId, parent.getLeftPlayerId(), false);
        TournamentTeamMember rightCaptain = memberByCaptain(tournamentId, parent.getRightPlayerId(), true);
        TournamentTeamMember rightRegular = memberByCaptain(tournamentId, parent.getRightPlayerId(), false);

        mockMvc.perform(put("/api/v1/matches/{id}/team-lineup", parent.getId())
                        .header("Authorization", "Bearer test-token")
                        .with(withLock(parent.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sudirmanLineupBody(
                                leftCaptain.getId(), leftRegular.getId(),
                                rightCaptain.getId(), rightRegular.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        return parent;
    }

    private TournamentTeamMember memberByCaptain(String tournamentId, String participantId, boolean captain) {
        TournamentTeamMember member = tournamentTeamMemberMapper.selectOne(new QueryWrapper<TournamentTeamMember>()
                .eq("tournament_id", tournamentId)
                .eq("participant_id", participantId)
                .eq("is_captain", captain));
        assertNotNull(member);
        return member;
    }

    private String sudirmanLineupBody(String leftCaptain, String leftMember, String rightCaptain, String rightMember) {
        return """
                {
                  "items": [
                    {"itemCode": "MS", "leftMemberIds": ["%s"], "rightMemberIds": ["%s"]},
                    {"itemCode": "WS", "leftMemberIds": ["%s"], "rightMemberIds": ["%s"]},
                    {"itemCode": "MD", "leftMemberIds": ["%s", "%s"], "rightMemberIds": ["%s", "%s"]},
                    {"itemCode": "WD", "leftMemberIds": ["%s", "%s"], "rightMemberIds": ["%s", "%s"]},
                    {"itemCode": "XD", "leftMemberIds": ["%s", "%s"], "rightMemberIds": ["%s", "%s"]}
                  ]
                }
                """.formatted(
                leftCaptain, rightCaptain,
                leftMember, rightMember,
                leftCaptain, leftMember, rightCaptain, rightMember,
                leftMember, leftCaptain, rightMember, rightCaptain,
                leftCaptain, leftMember, rightCaptain, rightMember
        );
    }

    private String createAndGetId(String body) throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).path("data").path("tournamentId").asText();
    }

    private String twoTeamBody() {
        return """
                {
                  "sportType": 0,
                  "participantType": 1,
                  "name": "Void test team 2",
                  "tournamentType": 0,
                  "teams": [
                    {"name": "Team A", "members": [
                      {"name": "A Member", "captain": false},
                      {"name": "A Captain", "captain": true}
                    ]},
                    {"name": "Team B", "members": [
                      {"name": "B Captain", "captain": true},
                      {"name": "B Member", "captain": false}
                    ]}
                  ],
                  "rule": {"bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "enableDeuce": true, "capPoint": 30}
                }
                """;
    }

    private String fourTeamBody() {
        return """
                {
                  "sportType": 0,
                  "participantType": 1,
                  "name": "Void test team 4",
                  "tournamentType": 0,
                  "teams": [
                    {"name": "Team A", "members": [
                      {"name": "A Captain", "captain": true},
                      {"name": "A Member", "captain": false}
                    ]},
                    {"name": "Team B", "members": [
                      {"name": "B Captain", "captain": true},
                      {"name": "B Member", "captain": false}
                    ]},
                    {"name": "Team C", "members": [
                      {"name": "C Captain", "captain": true},
                      {"name": "C Member", "captain": false}
                    ]},
                    {"name": "Team D", "members": [
                      {"name": "D Captain", "captain": true},
                      {"name": "D Member", "captain": false}
                    ]}
                  ],
                  "rule": {"bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "enableDeuce": true, "capPoint": 30}
                }
                """;
    }

    private User buildUser(String id) {
        User user = new User();
        user.setId(id);
        user.setOpenid("openid-" + id);
        user.setNickname(id);
        user.setAvatarUrl("https://example.com/avatar.png");
        user.setProfileCompleted(true);
        return user;
    }

    /** 与 controller.MatchLockTestSupport 同语义（包外不可见，测试内复刻）：给场次写活动锁并附带锁请求头 */
    private RequestPostProcessor withLock(String matchId) {
        return request -> {
            String lockToken = "test-lock-" + matchId;
            MatchRecord update = new MatchRecord();
            update.setId(matchId);
            update.setLockedByUserId("user-1");
            update.setLockToken(lockToken);
            update.setLockExpireTime(LocalDateTime.now().plusMinutes(5));
            matchRecordMapper.updateById(update);
            request.addHeader("X-Match-Lock-Token", lockToken);
            return request;
        };
    }
}
