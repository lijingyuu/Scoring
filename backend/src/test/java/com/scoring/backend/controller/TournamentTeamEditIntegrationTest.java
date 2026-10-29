package com.scoring.backend.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchLineupConfig;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.TeamMatchItem;
import com.scoring.backend.domain.entity.Tournament;
 import com.scoring.backend.domain.entity.MatchRecord;
 import com.scoring.backend.mapper.MatchEventMapper;
 import com.scoring.backend.mapper.MatchLineupConfigMapper;
 import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.TournamentTeamMemberMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 创建者编辑队伍（改队名/追加队员/修改队员姓名号码/队长、删除队员）集成测试。
 * 有意不覆盖：增删队伍（需求收窄，接口不支持）。
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:team_edit_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret"
})
class TournamentTeamEditIntegrationTest {

    @Autowired
    private com.scoring.backend.mapper.TournamentDivisionMapper tournamentDivisionMapper;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TournamentMapper tournamentMapper;

    @Autowired
    private PlayerMapper playerMapper;

    @Autowired
    private TournamentTeamMemberMapper tournamentTeamMemberMapper;
 
     @Autowired
     private MatchRecordMapper matchRecordMapper;

     @Autowired
     private TournamentRefereeGrantMapper tournamentRefereeGrantMapper;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private TeamMatchItemMapper teamMatchItemMapper;

    @Autowired
    private MatchLineupConfigMapper matchLineupConfigMapper;

    @Autowired
    private MatchEventMapper matchEventMapper;

    @MockBean
    private AuthService authService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        tournamentRefereeGrantMapper.delete(new QueryWrapper<>());
        tournamentTeamMemberMapper.delete(new QueryWrapper<>());
        matchEventMapper.delete(new QueryWrapper<>());
        matchLineupConfigMapper.delete(new QueryWrapper<>());
        teamMatchItemMapper.delete(new QueryWrapper<>());
        playerMapper.delete(new QueryWrapper<>());
        tournamentMapper.delete(new QueryWrapper<>());
        tournamentDivisionMapper.delete(new QueryWrapper<>());
        userMapper.delete(new QueryWrapper<>());
        userMapper.insert(buildUser("user-1"));
    }

    @Test
    void teamsVO_exposesCreatorFlagForEditEntry() throws Exception {
        String tournamentId = createVolleyballTournament();

        mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId).header("Authorization", "Bearer creator-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.creator").value(true));

        when(authService.verifyToken(eq("other-token"))).thenReturn("user-2");
        mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId).header("Authorization", "Bearer other-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.creator").value(false));
    }

    @Test
    void creator_canRenameTeamAndAppendVolleyballMembers() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "雷暴更名",
                                  "addMembers": [
                                    {"name": "新队员七", "jerseyNumber": 7, "libero": false},
                                    {"name": "自由人八", "jerseyNumber": 8, "libero": true}
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        Player team = playerMapper.selectById(teamId);
        assertNotNull(team);
        assertEquals("雷暴更名", team.getName());

        List<TournamentTeamMember> members = tournamentTeamMemberMapper.selectList(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)
                        .orderByAsc("display_order"));
        assertEquals(8, members.size());
        TournamentTeamMember appended = members.get(6);
        assertEquals("新队员七", appended.getName());
        assertEquals(7, appended.getJerseyNumber());
        assertEquals(false, appended.getLibero());
        assertEquals(7, appended.getDisplayOrder());
        TournamentTeamMember libero = members.get(7);
        assertEquals("自由人八", libero.getName());
        assertEquals(8, libero.getJerseyNumber());
        assertEquals(true, libero.getLibero());

        mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId).header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.teams[0].name").value("雷暴更名"))
                .andExpect(jsonPath("$.data.teams[0].memberCount").value(8));
    }

    /**
     * player.name / tournament_team_member.name 列宽 64：超长必须在校验层以 400 拦下，
     * 不能漏到数据库截断异常炸成 500（2026-10-29 混沌冒烟 P1）。
     */
    @Test
    void nameLength_over64_rejectedWith400() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String longName = "超".repeat(65);

        // 改队名超长
        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("name", longName))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("队名不能超过64个字符"));

        // 追加队员超长（球衣号未占用，确保失败只能来自姓名长度）
        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "addMembers", List.of(java.util.Map.of("name", longName, "jerseyNumber", 99))))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("队员姓名不能超过64个字符"));

        // 修改已有队员姓名超长
        TournamentTeamMember first = tournamentTeamMemberMapper.selectList(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)).get(0);
        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "updateMembers", List.of(java.util.Map.of("memberId", first.getId(), "name", longName))))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("队员姓名不能超过64个字符"));

        // 边界：恰好 64 字符应成功
        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("name", "好".repeat(64)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void finishedTournament_shouldAllowRenameAndMemberEdit() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        Tournament finished = new Tournament();
        finished.setId(tournamentId);
        finished.setStatus(2);
        tournamentMapper.updateById(finished);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"addMembers\": [{\"name\": \"完赛后加人\", \"jerseyNumber\": 9}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(7, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"完赛改名\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        assertEquals("完赛改名", playerMapper.selectById(teamId).getName());
    }

    @Test
    void volleyball_appendMember_withDuplicateJerseyRejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"addMembers": [{"name": "号码冲突", "jerseyNumber": 1}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("雷暴 球衣号码 1 已被使用"));

        assertEquals(6, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
    }

    @Test
    void volleyball_appendMember_withoutJerseyRejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"addMembers": [{"name": "无号码"}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("雷暴 新队员需要有效球衣号码"));
    }

    @Test
    void appendSecondCaptain_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"addMembers": [{"name": "第二个队长", "jerseyNumber": 9, "captain": true}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("雷暴 全队必须有且仅有1名队长"));
    }

    @Test
    void badmintonTeam_renameSucceedsAndJerseyIgnored() throws Exception {
        String tournamentId = createBadmintonTeamTournament();
        String teamId = firstTeamId(tournamentId, "鹰队");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "新队名", "addMembers": [{"name": "新成员", "jerseyNumber": 99}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        List<TournamentTeamMember> members = tournamentTeamMemberMapper.selectList(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId));
        assertEquals(3, members.size());
        TournamentTeamMember appended = members.stream()
                .filter(member -> "新成员".equals(member.getName()))
                .findFirst().orElseThrow();
        assertEquals(null, appended.getJerseyNumber());
        assertEquals(false, appended.getLibero());
    }

    @Test
    void nonCreator_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        when(authService.verifyToken(eq("other-token"))).thenReturn("user-2");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer other-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "越权改名"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("仅创建者或赛务管理员可操作"));

        assertEquals("雷暴", playerMapper.selectById(teamId).getName());
    }

    @Test
    void adminReferee_canRenameTeamAndAppendMembers() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        grantRole(tournamentId, "user-2", TournamentRefereeGrant.GRANT_ROLE_ADMIN);
        when(authService.verifyToken(eq("other-token"))).thenReturn("user-2");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer other-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "管理员改名", "addMembers": [{"name": "管理员加人", "jerseyNumber": 9}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals("管理员改名", playerMapper.selectById(teamId).getName());
        assertEquals(7, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
    }

    @Test
    void scorerReferee_cannotRenameTeam() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        grantRole(tournamentId, "user-2", TournamentRefereeGrant.GRANT_ROLE_SCORER);
        when(authService.verifyToken(eq("other-token"))).thenReturn("user-2");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer other-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "越权改名"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("仅创建者或赛务管理员可操作"));

        assertEquals("雷暴", playerMapper.selectById(teamId).getName());
    }

    @Test
    void archivedTournament_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        Tournament tournament = tournamentMapper.selectById(tournamentId);
        tournament.setArchived(true);
        tournamentMapper.updateById(tournament);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "归档后改名"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));
    }

    @Test
    void emptyUpdate_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("没有需要保存的修改"));
    }

    @Test
    void volleyball_updateMemberNameAndJersey_succeeds() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberId = findMemberId(teamId, 2);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"updateMembers": [{"memberId": "%s", "name": " 改名二号 ", "jerseyNumber": 22}]}
                                """.formatted(memberId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        TournamentTeamMember member = tournamentTeamMemberMapper.selectById(memberId);
        assertEquals("改名二号", member.getName());
        assertEquals(22, member.getJerseyNumber());
    }

    @Test
    void volleyball_updateJersey_toUsedNumberRejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberId = findMemberId(teamId, 2);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"updateMembers": [{"memberId": "%s", "jerseyNumber": 1}]}
                                """.formatted(memberId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("雷暴 球衣号码 1 已被使用"));

        assertEquals(2, tournamentTeamMemberMapper.selectById(memberId).getJerseyNumber());
    }

    @Test
    void volleyball_swapJerseyNumbers_inOneRequest_succeeds() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberOne = findMemberId(teamId, 1);
        String memberTwo = findMemberId(teamId, 2);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"updateMembers": [
                                  {"memberId": "%s", "jerseyNumber": 2},
                                  {"memberId": "%s", "jerseyNumber": 1}
                                ]}
                                """.formatted(memberOne, memberTwo)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(2, tournamentTeamMemberMapper.selectById(memberOne).getJerseyNumber());
        assertEquals(1, tournamentTeamMemberMapper.selectById(memberTwo).getJerseyNumber());
    }

    @Test
    void badminton_updateMemberName_succeedsAndJerseyIgnored() throws Exception {
        String tournamentId = createBadmintonTeamTournament();
        String teamId = firstTeamId(tournamentId, "鹰队");
        String memberId = findMemberId(teamId, null);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"updateMembers": [{"memberId": "%s", "name": "队员乙改", "jerseyNumber": 9}]}
                                """.formatted(memberId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        TournamentTeamMember member = tournamentTeamMemberMapper.selectById(memberId);
        assertEquals("队员乙改", member.getName());
        assertEquals(null, member.getJerseyNumber());
    }

    @Test
    void updateNonexistentMember_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"updateMembers": [{"memberId": "not-exist", "name": "幽灵"}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("队员不存在或已被删除"));
    }

    @Test
    void updateMemberWithSameValues_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberId = findMemberId(teamId, 2);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"updateMembers": [{"memberId": "%s", "name": "二号", "jerseyNumber": 2}]}
                                """.formatted(memberId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("没有需要保存的修改"));
    }
 
     @Test
     void getTeams_individualTournament_shouldReturnPlayersAndTournamentStatus() throws Exception {
         String tournamentId = createBadmintonIndividualTournament();
 
         mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId)
                         .header("Authorization", "Bearer test-token"))
                 .andExpect(status().isOk())
                 .andExpect(jsonPath("$.code").value(0))
                 .andExpect(jsonPath("$.data.tournamentStatus").value(1))
                 .andExpect(jsonPath("$.data.started").value(false))
                 .andExpect(jsonPath("$.data.teams.length()").value(2))
                 .andExpect(jsonPath("$.data.teams[0].name").value("选手甲"))
                 .andExpect(jsonPath("$.data.teams[0].memberCount").value(0))
                 .andExpect(jsonPath("$.data.teams[1].name").value("选手乙"));
     }
 
     @Test
     void updateTeam_individual_beforeStart_shouldRenamePlayer() throws Exception {
         String tournamentId = createBadmintonIndividualTournament();
         String playerId = firstPlayerId(tournamentId, "选手甲");
 
         mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, playerId)
                         .header("Authorization", "Bearer test-token")
                         .contentType(MediaType.APPLICATION_JSON)
                         .content("""
                                 {"name": "选手甲改名"}
                                 """))
                 .andExpect(status().isOk())
                 .andExpect(jsonPath("$.code").value(0));
 
         mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId)
                         .header("Authorization", "Bearer test-token"))
                 .andExpect(status().isOk())
                 .andExpect(jsonPath("$.data.teams[0].name").value("选手甲改名"));
     }
 
     @Test
     void updateTeam_individual_afterStart_shouldAllowRename() throws Exception {
         String tournamentId = createBadmintonIndividualTournament();
         String playerId = firstPlayerId(tournamentId, "选手甲");
 
         // 模拟已有比赛开始（设置执裁锁/比分痕迹）
         MatchRecord match = matchRecordMapper.selectOne(new QueryWrapper<MatchRecord>()
                 .eq("tournament_id", tournamentId)
                 .last("LIMIT 1"));
         assertNotNull(match);
         MatchRecord trace = new MatchRecord();
         trace.setId(match.getId());
         trace.setLockToken("mock-ref-lock");
         matchRecordMapper.updateById(trace);
 
         mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, playerId)
                         .header("Authorization", "Bearer test-token")
                         .contentType(MediaType.APPLICATION_JSON)
                         .content("""
                                 {"name": "开赛后改名"}
                                 """))
                 .andExpect(status().isOk())
                 .andExpect(jsonPath("$.code").value(0));

         assertEquals("开赛后改名", playerMapper.selectById(playerId).getName());
     }
 
     @Test
     void updateTeam_individual_withMemberEdit_shouldReject() throws Exception {
         String tournamentId = createBadmintonIndividualTournament();
         String playerId = firstPlayerId(tournamentId, "选手甲");
 
         mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, playerId)
                         .header("Authorization", "Bearer test-token")
                         .contentType(MediaType.APPLICATION_JSON)
                         .content("""
                                 {
                                   "name": "新名字",
                                   "addMembers": [{"name": "不该有的队员"}]
                                 }
                                 """))
                 .andExpect(status().isBadRequest())
                 .andExpect(jsonPath("$.message").value("个人赛仅支持修改选手姓名"));
     }
 
     @Test
     void updateTeam_individual_blankName_shouldReject() throws Exception {
         String tournamentId = createBadmintonIndividualTournament();
         String playerId = firstPlayerId(tournamentId, "选手甲");
 
         mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, playerId)
                         .header("Authorization", "Bearer test-token")
                         .contentType(MediaType.APPLICATION_JSON)
                         .content("""
                                 {"name": "   "}
                                 """))
                 .andExpect(status().isBadRequest())
                 .andExpect(jsonPath("$.message").value("选手姓名不能为空"));
     }

    @Test
    void removeRegularMember_succeeds() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberId = findMemberId(teamId, 3);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["%s"]}
                                """.formatted(memberId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(5, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
        assertEquals(null, tournamentTeamMemberMapper.selectById(memberId));
    }

    @Test
    void removeMember_inLineupConfig_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberId = findMemberId(teamId, 2);
        String matchId = firstMatchId(tournamentId);

        MatchLineupConfig lineup = new MatchLineupConfig();
        lineup.setMatchId(matchId);
        lineup.setGameNo(1);
        lineup.setLeftCourtJson("[\"%s\"]".formatted(memberId));
        lineup.setRightCourtJson("[]");
        lineup.setLeftMiddlePairIndexesJson("[]");
        lineup.setRightMiddlePairIndexesJson("[]");
        lineup.setServeSide("left");
        matchLineupConfigMapper.insert(lineup);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["%s"]}
                                """.formatted(memberId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("该队员已出现在比赛记录（阵容/团体子场）中，不可删除"));

        assertEquals(6, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
    }

    @Test
    void removeMember_inTeamMatchItem_rejected() throws Exception {
        String tournamentId = createBadmintonTeamTournament();
        String teamId = firstTeamId(tournamentId, "鹰队");
        String memberId = findMemberId(teamId, null);

        TeamMatchItem item = new TeamMatchItem();
        item.setMatchId("match-fake");
        item.setTournamentId(tournamentId);
        item.setDisplayOrder(1);
        item.setItemCode("M1");
        item.setItemName("男单");
        item.setPlayerCount(1);
        item.setLeftMemberIdsJson("[\"%s\"]".formatted(memberId));
        item.setRightMemberIdsJson("[]");
        item.setStatus(0);
        teamMatchItemMapper.insert(item);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["%s"]}
                                """.formatted(memberId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("该队员已出现在比赛记录（阵容/团体子场）中，不可删除"));
    }

    @Test
    void removeMember_inMatchEventSnapshot_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberId = findMemberId(teamId, 2);
        String matchId = firstMatchId(tournamentId);

        MatchEvent event = new MatchEvent();
        event.setMatchId(matchId);
        event.setEventSeq(1);
        event.setEventType("roster_snapshot");
        event.setGameNo(1);
        event.setLeftScore(0);
        event.setRightScore(0);
        event.setServeSide("left");
        event.setPayloadJson("{\"leftMembers\":[{\"id\":\"%s\",\"name\":\"二号\"}],\"rightMembers\":[]}".formatted(memberId));
        matchEventMapper.insert(event);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["%s"]}
                                """.formatted(memberId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("该队员已出现在比赛记录（阵容/团体子场）中，不可删除"));
    }

    @Test
    void removeCaptain_withoutReplacement_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String captainId = findMemberId(teamId, 1);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["%s"]}
                                """.formatted(captainId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("雷暴 全队必须有且仅有1名队长"));

        assertEquals(6, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
    }

    @Test
    void removeCaptain_andSetNewCaptain_sameRequest_succeeds() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String captainId = findMemberId(teamId, 1);
        String successorId = findMemberId(teamId, 2);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "removeMemberIds": ["%s"],
                                  "updateMembers": [{"memberId": "%s", "captain": true}]
                                }
                                """.formatted(captainId, successorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(5, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
        assertEquals(null, tournamentTeamMemberMapper.selectById(captainId));
        assertEquals(true, tournamentTeamMemberMapper.selectById(successorId).getCaptain());
        assertEquals(1, tournamentTeamMemberMapper.selectList(new QueryWrapper<TournamentTeamMember>()
                .eq("participant_id", teamId).eq("is_captain", true)).size());
    }

    @Test
    void setCaptain_alone_succeeds_oldCaptainAutoUnset() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String oldCaptainId = findMemberId(teamId, 1);
        String successorId = findMemberId(teamId, 3);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"updateMembers": [{"memberId": "%s", "captain": true}]}
                                """.formatted(successorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(true, tournamentTeamMemberMapper.selectById(successorId).getCaptain());
        assertEquals(false, tournamentTeamMemberMapper.selectById(oldCaptainId).getCaptain());
    }

    @Test
    void setCaptain_explicitFalseOnOldCaptain_succeeds() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String oldCaptainId = findMemberId(teamId, 1);
        String successorId = findMemberId(teamId, 3);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "updateMembers": [
                                    {"memberId": "%s", "captain": true},
                                    {"memberId": "%s", "captain": false}
                                  ]
                                }
                                """.formatted(successorId, oldCaptainId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(true, tournamentTeamMemberMapper.selectById(successorId).getCaptain());
        assertEquals(false, tournamentTeamMemberMapper.selectById(oldCaptainId).getCaptain());
    }

    @Test
    void setCaptain_twoInOneRequest_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberTwo = findMemberId(teamId, 2);
        String memberThree = findMemberId(teamId, 3);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "updateMembers": [
                                    {"memberId": "%s", "captain": true},
                                    {"memberId": "%s", "captain": true}
                                  ]
                                }
                                """.formatted(memberTwo, memberThree)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("雷暴 同一请求只能将一名队员设为队长"));

        assertEquals(true, tournamentTeamMemberMapper.selectById(findMemberId(teamId, 1)).getCaptain());
    }

    @Test
    void removeMember_releasedJersey_reusableByNewMember() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberTwo = findMemberId(teamId, 2);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "removeMemberIds": ["%s"],
                                  "addMembers": [{"name": "接替二号", "jerseyNumber": 2}]
                                }
                                """.formatted(memberTwo)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(6, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
        TournamentTeamMember replacement = tournamentTeamMemberMapper.selectOne(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId).eq("jersey_number", 2));
        assertEquals("接替二号", replacement.getName());
    }

    @Test
    void removeAndUpdateSameMember_conflictRejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberTwo = findMemberId(teamId, 2);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "removeMemberIds": ["%s"],
                                  "updateMembers": [{"memberId": "%s", "name": "同名冲突"}]
                                }
                                """.formatted(memberTwo, memberTwo)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("同一队员不能同时删除和修改"));

        assertEquals("二号", tournamentTeamMemberMapper.selectById(memberTwo).getName());
    }

    @Test
    void removeNonexistentMember_rejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["not-exist"]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("队员不存在或已被删除"));
    }

    @Test
    void adminReferee_canRemoveMember() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberId = findMemberId(teamId, 3);
        grantRole(tournamentId, "user-2", TournamentRefereeGrant.GRANT_ROLE_ADMIN);
        when(authService.verifyToken(eq("other-token"))).thenReturn("user-2");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer other-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["%s"]}
                                """.formatted(memberId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(5, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
    }

    @Test
    void scorerReferee_cannotRemoveMember() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberId = findMemberId(teamId, 3);
        grantRole(tournamentId, "user-2", TournamentRefereeGrant.GRANT_ROLE_SCORER);
        when(authService.verifyToken(eq("other-token"))).thenReturn("user-2");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer other-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["%s"]}
                                """.formatted(memberId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("仅创建者或赛务管理员可操作"));

        assertEquals(6, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
    }

    @Test
    void archivedTournament_removeMemberRejected() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberId = findMemberId(teamId, 3);
        Tournament tournament = tournamentMapper.selectById(tournamentId);
        tournament.setArchived(true);
        tournamentMapper.updateById(tournament);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["%s"]}
                                """.formatted(memberId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));

        assertEquals(6, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
    }

    @Test
    void updateTeam_individual_withRemoveMemberIds_shouldReject() throws Exception {
        String tournamentId = createBadmintonIndividualTournament();
        String playerId = firstPlayerId(tournamentId, "选手甲");

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, playerId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["whatever"]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("个人赛仅支持修改选手姓名"));
    }

    @Test
    void doublesFormTournament_removeMember_rejected() throws Exception {
        // 个人双打形态：participantType=0 但搭档名单存在 tournament_team_member（历史/双打数据）。
        // 不得因成员数据兜底误判为团体赛：双打按 participant id 引用，删搭档会破坏结构。
        String tournamentId = createBadmintonIndividualTournament();
        String playerId = firstPlayerId(tournamentId, "选手甲");
        insertDoublesPartner(tournamentId, playerId, "搭档一", true, 1);
        insertDoublesPartner(tournamentId, playerId, "搭档二", false, 2);
        String memberId = tournamentTeamMemberMapper.selectOne(new QueryWrapper<TournamentTeamMember>()
                .eq("participant_id", playerId).last("LIMIT 1")).getId();

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, playerId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": ["%s"]}
                                """.formatted(memberId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("个人赛仅支持修改选手姓名"));

        assertEquals(2, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", playerId)));
    }

    @Test
    void doublesFormTournament_addMembers_rejected() throws Exception {
        String tournamentId = createBadmintonIndividualTournament();
        String playerId = firstPlayerId(tournamentId, "选手甲");
        insertDoublesPartner(tournamentId, playerId, "搭档一", true, 1);
        insertDoublesPartner(tournamentId, playerId, "搭档二", false, 2);

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, playerId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"addMembers": [{"name": "不该有的第三人"}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("个人赛仅支持修改选手姓名"));

        assertEquals(2, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", playerId)));
    }

    @Test
    void removeAllMembers_rejected_withKeepOneMessage() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        List<String> allMemberIds = tournamentTeamMemberMapper.selectList(
                        new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId))
                .stream().map(TournamentTeamMember::getId).toList();
        assertEquals(6, allMemberIds.size());
        String removeJson = allMemberIds.stream()
                .map(id -> "" + '"' + id + '"')
                .reduce((a, b) -> a + "," + b).orElseThrow();

        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"removeMemberIds": [%s]}
                                """.formatted(removeJson)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("队伍至少保留1名队员"));

        assertEquals(6, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
    }

    @Test
    void removeThenAdd_displayOrder_continuesFromMaxNotSize() throws Exception {
        String tournamentId = createVolleyballTournament();
        String teamId = firstTeamId(tournamentId, "雷暴");
        String memberFive = findMemberId(teamId, 5);
        String memberSix = findMemberId(teamId, 6);

        // 第一步：删 2 人（displayOrder 5、6）再补 1 人 → 补位者拿 7，名单变为 {1,2,3,4,7}
        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "removeMemberIds": ["%s", "%s"],
                                  "addMembers": [{"name": "补位七", "jerseyNumber": 7}]
                                }
                                """.formatted(memberFive, memberSix)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // 第二步：再删 2 人（displayOrder 4、7）加 1 人 → 新队员 displayOrder 应为原 max+1 = 8，
        // 而非按 size 基线算出的 6/7（复用或跳跃）
        String memberFour = findMemberId(teamId, 4);
        String memberSeven = findMemberId(teamId, 7);
        mockMvc.perform(put("/api/v1/tournaments/{id}/teams/{participantId}", tournamentId, teamId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "removeMemberIds": ["%s", "%s"],
                                  "addMembers": [{"name": "新队员", "jerseyNumber": 9}]
                                }
                                """.formatted(memberFour, memberSeven)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        TournamentTeamMember added = tournamentTeamMemberMapper.selectOne(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId).eq("jersey_number", 9));
        assertNotNull(added);
        assertEquals("新队员", added.getName());
        assertEquals(8, added.getDisplayOrder());
        assertEquals(4, tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", teamId)));
    }

    private void insertDoublesPartner(String tournamentId, String participantId, String name,
                                      boolean captain, int displayOrder) {
        TournamentTeamMember member = new TournamentTeamMember();
        member.setTournamentId(tournamentId);
        member.setParticipantId(participantId);
        member.setName(name);
        member.setCaptain(captain);
        member.setDisplayOrder(displayOrder);
        tournamentTeamMemberMapper.insert(member);
    }

    private void grantRole(String tournamentId, String userId, String grantRole) {
        TournamentRefereeGrant grant = new TournamentRefereeGrant();
        grant.setId("grant-" + tournamentId + "-" + userId);
        grant.setTournamentId(tournamentId);
        grant.setUserId(userId);
        grant.setGrantRole(grantRole);
        tournamentRefereeGrantMapper.insert(grant);
    }

    private String findMemberId(String teamId, Integer jerseyNumber) {
        TournamentTeamMember member = tournamentTeamMemberMapper.selectOne(new QueryWrapper<TournamentTeamMember>()
                .eq("participant_id", teamId)
                .eq(jerseyNumber != null, "jersey_number", jerseyNumber)
                .last("LIMIT 1"));
        assertNotNull(member);
        return member.getId();
    }

    private String firstMatchId(String tournamentId) {
        MatchRecord match = matchRecordMapper.selectOne(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", tournamentId)
                .last("LIMIT 1"));
        assertNotNull(match);
        return match.getId();
    }

    private String createVolleyballTournament() throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 1,
                                  "name": "排球团体赛",
                                  "location": "体育馆",
                                  "tournamentType": 2,
                                  "roundRobinRounds": 1,
                                  "players": [],
                                  "teams": [
                                    {"name": "雷暴", "members": [
                                      {"name": "一号", "jerseyNumber": 1, "captain": true},
                                      {"name": "二号", "jerseyNumber": 2},
                                      {"name": "三号", "jerseyNumber": 3},
                                      {"name": "四号", "jerseyNumber": 4},
                                      {"name": "五号", "jerseyNumber": 5},
                                      {"name": "六号", "jerseyNumber": 6}
                                    ]},
                                    {"name": "闪电", "members": [
                                      {"name": "甲一", "jerseyNumber": 1, "captain": true},
                                      {"name": "甲二", "jerseyNumber": 2},
                                      {"name": "甲三", "jerseyNumber": 3},
                                      {"name": "甲四", "jerseyNumber": 4},
                                      {"name": "甲五", "jerseyNumber": 5},
                                      {"name": "甲六", "jerseyNumber": 6}
                                    ]}
                                  ],
                                  "rule": {"bestOf": 5, "gamesToWin": 3}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data").path("tournamentId").asText();
    }

    private String createBadmintonTeamTournament() throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 0,
                                  "participantType": 1,
                                  "teamMatchTemplate": 1,
                                  "name": "羽毛球团体赛",
                                  "tournamentType": 0,
                                  "teams": [
                                    {"name": "鹰队", "members": [
                                      {"name": "队长甲", "captain": true},
                                      {"name": "队员乙"}
                                    ]},
                                    {"name": "隼队", "members": [
                                      {"name": "队长丙", "captain": true},
                                      {"name": "队员丁"}
                                    ]}
                                  ]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("data").path("tournamentId").asText();
    }

    private String firstTeamId(String tournamentId, String teamName) {
        Player team = playerMapper.selectOne(new QueryWrapper<Player>()
                .eq("tournament_id", tournamentId)
                .eq("name", teamName));
        assertNotNull(team);
        assertTrue(tournamentTeamMemberMapper.selectCount(
                new QueryWrapper<TournamentTeamMember>().eq("participant_id", team.getId())) > 0);
        return team.getId();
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
 
     private String createBadmintonIndividualTournament() throws Exception {
         String response = mockMvc.perform(post("/api/v1/tournaments")
                         .header("Authorization", "Bearer test-token")
                         .contentType(MediaType.APPLICATION_JSON)
                         .content("""
                                 {
                                   "sportType": 0,
                                   "participantType": 0,
                                   "name": "羽毛球单打测试赛",
                                   "tournamentType": 0,
                                   "players": [
                                     {"name": "选手甲", "seed": 1},
                                     {"name": "选手乙"}
                                   ]
                                 }
                                 """))
                 .andExpect(status().isOk())
                 .andExpect(jsonPath("$.code").value(0))
                 .andReturn().getResponse().getContentAsString();
         return objectMapper.readTree(response).path("data").path("tournamentId").asText();
     }
 
     private String firstPlayerId(String tournamentId, String playerName) {
         Player player = playerMapper.selectOne(new QueryWrapper<Player>()
                 .eq("tournament_id", tournamentId)
                 .eq("name", playerName));
         assertNotNull(player);
         return player.getId();
     }
}
