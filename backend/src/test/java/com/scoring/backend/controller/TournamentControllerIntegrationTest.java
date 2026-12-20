package com.scoring.backend.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentRankingConfigMapper;
import com.scoring.backend.mapper.TournamentRefereeConfigMapper;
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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.scoring.backend.controller.MatchLockTestSupport.withMatchLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:volleyball_create_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret"
})
class TournamentControllerIntegrationTest {

    @Autowired
    private com.scoring.backend.mapper.TournamentDivisionMapper tournamentDivisionMapper;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TournamentMapper tournamentMapper;

    @Autowired
    private TournamentRankingConfigMapper tournamentRankingConfigMapper;

    @Autowired
    private PlayerMapper playerMapper;

    @Autowired
    private TournamentTeamMemberMapper tournamentTeamMemberMapper;

    @Autowired
    private MatchRecordMapper matchRecordMapper;

    @Autowired
    private MatchEventMapper matchEventMapper;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private TournamentRefereeConfigMapper tournamentRefereeConfigMapper;

    @Autowired
    private TournamentRefereeGrantMapper tournamentRefereeGrantMapper;

    @Autowired
    private com.scoring.backend.mapper.TournamentQualificationOverrideMapper tournamentQualificationOverrideMapper;

    @MockBean
    private AuthService authService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        tournamentQualificationOverrideMapper.delete(new QueryWrapper<>());
        matchEventMapper.delete(new QueryWrapper<>());
        matchRecordMapper.delete(new QueryWrapper<>());
        tournamentRankingConfigMapper.delete(new QueryWrapper<>());
        tournamentTeamMemberMapper.delete(new QueryWrapper<>());
        playerMapper.delete(new QueryWrapper<>());
        tournamentMapper.delete(new QueryWrapper<>());
        tournamentDivisionMapper.delete(new QueryWrapper<>());
        tournamentRefereeGrantMapper.delete(new QueryWrapper<>());
        tournamentRefereeConfigMapper.delete(new QueryWrapper<>());
        userMapper.delete(new QueryWrapper<>());
        userMapper.insert(buildUser("user-1", "openid-user-1", true));
    }

    @Test
    void createVolleyballTournament_shouldUseTeamsInsteadOfPlayers() throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 1,
                                  "name": "排球测试赛",
                                  "location": "测试球馆",
                                  "tournamentType": 0,
                                  "players": [],
                                  "teams": [
                                    {
                                      "name": "A队",
                                      "members": [
                                        {"name": "张一", "jerseyNumber": 1, "libero": false, "captain": true},
                                        {"name": "张二", "jerseyNumber": 2, "libero": false, "captain": false},
                                        {"name": "张三", "jerseyNumber": 3, "libero": false, "captain": false},
                                        {"name": "张四", "jerseyNumber": 4, "libero": false, "captain": false},
                                        {"name": "张五", "jerseyNumber": 5, "libero": false, "captain": false},
                                        {"name": "张六", "jerseyNumber": 6, "libero": false, "captain": false},
                                        {"name": "张七", "jerseyNumber": 7, "libero": false, "captain": false},
                                        {"name": "张八", "jerseyNumber": 8, "libero": false, "captain": false},
                                        {"name": "张九", "jerseyNumber": 9, "libero": false, "captain": false},
                                        {"name": "张十", "jerseyNumber": 10, "libero": false, "captain": false},
                                        {"name": "张十一", "jerseyNumber": 11, "libero": false, "captain": false},
                                        {"name": "张十二", "jerseyNumber": 12, "libero": false, "captain": false}
                                      ]
                                    },
                                    {
                                      "name": "B队",
                                      "members": [
                                        {"name": "李一", "jerseyNumber": 1, "libero": false, "captain": true},
                                        {"name": "李二", "jerseyNumber": 2, "libero": false, "captain": false},
                                        {"name": "李三", "jerseyNumber": 3, "libero": false, "captain": false},
                                        {"name": "李四", "jerseyNumber": 4, "libero": false, "captain": false},
                                        {"name": "李五", "jerseyNumber": 5, "libero": false, "captain": false},
                                        {"name": "李六", "jerseyNumber": 6, "libero": false, "captain": false},
                                        {"name": "李七", "jerseyNumber": 7, "libero": false, "captain": false},
                                        {"name": "李八", "jerseyNumber": 8, "libero": false, "captain": false},
                                        {"name": "李九", "jerseyNumber": 9, "libero": false, "captain": false},
                                        {"name": "李十", "jerseyNumber": 10, "libero": false, "captain": false},
                                        {"name": "李十一", "jerseyNumber": 11, "libero": false, "captain": false},
                                        {"name": "李十二", "jerseyNumber": 12, "libero": false, "captain": false}
                                      ]
                                    }
                                  ],
                                  "rule": {
                                    "bestOf": 3,
                                    "gamesToWin": 2
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tournamentId").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode root = objectMapper.readTree(response);
        String tournamentId = root.path("data").path("tournamentId").asText();
        assertNotNull(tournamentId);

        Tournament tournament = tournamentMapper.selectById(tournamentId);
        assertNotNull(tournament);
        assertEquals(1, tournament.getSportType());

        List<Player> participants = playerMapper.selectList(
                new QueryWrapper<Player>().eq("tournament_id", tournamentId)
        );
        assertEquals(2, participants.size());

        List<TournamentTeamMember> members = tournamentTeamMemberMapper.selectList(
                new QueryWrapper<TournamentTeamMember>().eq("tournament_id", tournamentId)
        );
        assertEquals(24, members.size());
    }

    @Test
    void createVolleyballGroupTournament_shouldGenerateGroupMatches() throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 1,
                                  "name": "排球小组赛测试",
                                  "location": "测试球馆",
                                  "tournamentType": 1,
                                  "knockoutSlots": 4,
                                  "qualifiersPerGroup": 2,
                                  "players": [],
                                  "teams": [
                                    {"name": "A队", "members": [{"name": "A1", "jerseyNumber": 1, "captain": true}, {"name": "A2", "jerseyNumber": 2, "captain": false}, {"name": "A3", "jerseyNumber": 3, "captain": false}, {"name": "A4", "jerseyNumber": 4, "captain": false}, {"name": "A5", "jerseyNumber": 5, "captain": false}, {"name": "A6", "jerseyNumber": 6, "captain": false}]},
                                    {"name": "B队", "members": [{"name": "B1", "jerseyNumber": 1, "captain": true}, {"name": "B2", "jerseyNumber": 2, "captain": false}, {"name": "B3", "jerseyNumber": 3, "captain": false}, {"name": "B4", "jerseyNumber": 4, "captain": false}, {"name": "B5", "jerseyNumber": 5, "captain": false}, {"name": "B6", "jerseyNumber": 6, "captain": false}]},
                                    {"name": "C队", "members": [{"name": "C1", "jerseyNumber": 1, "captain": true}, {"name": "C2", "jerseyNumber": 2, "captain": false}, {"name": "C3", "jerseyNumber": 3, "captain": false}, {"name": "C4", "jerseyNumber": 4, "captain": false}, {"name": "C5", "jerseyNumber": 5, "captain": false}, {"name": "C6", "jerseyNumber": 6, "captain": false}]},
                                    {"name": "D队", "members": [{"name": "D1", "jerseyNumber": 1, "captain": true}, {"name": "D2", "jerseyNumber": 2, "captain": false}, {"name": "D3", "jerseyNumber": 3, "captain": false}, {"name": "D4", "jerseyNumber": 4, "captain": false}, {"name": "D5", "jerseyNumber": 5, "captain": false}, {"name": "D6", "jerseyNumber": 6, "captain": false}]},
                                    {"name": "E队", "members": [{"name": "E1", "jerseyNumber": 1, "captain": true}, {"name": "E2", "jerseyNumber": 2, "captain": false}, {"name": "E3", "jerseyNumber": 3, "captain": false}, {"name": "E4", "jerseyNumber": 4, "captain": false}, {"name": "E5", "jerseyNumber": 5, "captain": false}, {"name": "E6", "jerseyNumber": 6, "captain": false}]},
                                    {"name": "F队", "members": [{"name": "F1", "jerseyNumber": 1, "captain": true}, {"name": "F2", "jerseyNumber": 2, "captain": false}, {"name": "F3", "jerseyNumber": 3, "captain": false}, {"name": "F4", "jerseyNumber": 4, "captain": false}, {"name": "F5", "jerseyNumber": 5, "captain": false}, {"name": "F6", "jerseyNumber": 6, "captain": false}]}
                                  ],
                                  "rule": {
                                    "bestOf": 3,
                                    "gamesToWin": 2
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tournamentId").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode root = objectMapper.readTree(response);
        String tournamentId = root.path("data").path("tournamentId").asText();
        Tournament tournament = tournamentMapper.selectById(tournamentId);
        assertNotNull(tournament);
        assertEquals(1, tournament.getTournamentType());
        assertEquals(4, tournament.getKnockoutSlots());
        assertEquals(2, tournament.getQualifiersPerGroup());
        assertEquals(0, tournament.getCurrentStage());

        List<Player> participants = playerMapper.selectList(new QueryWrapper<Player>().eq("tournament_id", tournamentId));
        assertEquals(6, participants.size());
        long assignedGroups = participants.stream().filter(player -> player.getGroupNo() != null).count();
        assertEquals(6, assignedGroups);
    }

    @Test
    void getTeams_shouldReturnVolleyballTeamsWithCaptainFirstOrder() throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 1,
                                  "name": "排球队伍查看测试",
                                  "location": "测试馆",
                                  "tournamentType": 0,
                                  "players": [],
                                  "teams": [
                                    {
                                      "name": "星火队",
                                      "members": [
                                        {"name": "二号", "jerseyNumber": 2, "captain": false},
                                        {"name": "十号", "jerseyNumber": 10, "captain": false},
                                        {"name": "一号队长", "jerseyNumber": 1, "captain": true},
                                        {"name": "八号", "jerseyNumber": 8, "captain": false},
                                        {"name": "六号", "jerseyNumber": 6, "captain": false},
                                        {"name": "四号", "jerseyNumber": 4, "captain": false}
                                      ]
                                    },
                                    {
                                      "name": "远航队",
                                      "members": [
                                        {"name": "队长", "jerseyNumber": 12, "captain": true},
                                        {"name": "三号", "jerseyNumber": 3, "captain": false},
                                        {"name": "九号", "jerseyNumber": 9, "captain": false},
                                        {"name": "六号", "jerseyNumber": 6, "captain": false},
                                        {"name": "一号", "jerseyNumber": 1, "captain": false},
                                        {"name": "五号", "jerseyNumber": 5, "captain": false}
                                      ]
                                    }
                                  ],
                                  "rule": {
                                    "bestOf": 3,
                                    "gamesToWin": 2
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String tournamentId = objectMapper.readTree(response).path("data").path("tournamentId").asText();

        mockMvc.perform(get("/api/v1/tournaments/" + tournamentId + "/teams"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.teams[0].name").value("星火队"))
                .andExpect(jsonPath("$.data.teams[0].captainName").value("一号队长"))
                .andExpect(jsonPath("$.data.teams[0].members[0].name").value("一号队长"))
                .andExpect(jsonPath("$.data.teams[0].members[1].jerseyNumber").value(2))
                .andExpect(jsonPath("$.data.teams[0].members[2].jerseyNumber").value(4))
                .andExpect(jsonPath("$.data.teams[1].members[0].name").value("队长"))
                .andExpect(jsonPath("$.data.teams[1].members[1].jerseyNumber").value(1))
                .andExpect(jsonPath("$.data.teams[1].members[2].jerseyNumber").value(3));
    }

    @Test
    void getTeams_shouldRejectBadmintonTournament() throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 0,
                                  "name": "羽毛球测试赛",
                                  "location": "测试馆",
                                  "players": [
                                    {"name": "选手A", "seed": 1},
                                    {"name": "选手B", "seed": 2}
                                  ],
                                  "rule": {
                                    "bestOf": 3,
                                    "gamesToWin": 2,
                                    "pointsToWin": 21,
                                    "enableDeuce": true,
                                    "capPoint": 30
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String tournamentId = objectMapper.readTree(response).path("data").path("tournamentId").asText();

        // 2026-10 起个人赛也返回选手名单（P3-5 改名通道），不再 400 拒绝；
        // 详细语义由 TournamentTeamEditIntegrationTest 的 5 个 individual 用例覆盖。
        mockMvc.perform(get("/api/v1/tournaments/" + tournamentId + "/teams"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.participantType").value(0))
                .andExpect(jsonPath("$.data.teams.length()").value(2))
                .andExpect(jsonPath("$.data.teams[0].name").value("选手A"))
                .andExpect(jsonPath("$.data.teams[0].memberCount").value(0))
                .andExpect(jsonPath("$.data.teams[0].seedRank").value(1));
    }

    /**
     * canEdit 口径：未归档且（创建者或 ADMIN 授权）。
     * 小程序 team-edit 页面级校验与 teams.vue 编辑入口统一消费该字段，
     * 修复 ADMIN 授权用户被「仅创建者」页面拦截无法进编辑页的断链。
     */
    @Test
    void getTeams_canEditFollowsCreatorAdminAndArchivedRules() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");

        // 创建者：canEdit=true
        mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.creator").value(true))
                .andExpect(jsonPath("$.data.canEdit").value(true));

        // ADMIN（赛务编排密码授权）：creator=false 但 canEdit=true
        userMapper.insert(buildUser("user-2", "openid-admin", true));
        when(authService.verifyToken("admin-token")).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"9876543210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantRole").value("ADMIN"));

        mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId)
                        .header("Authorization", "Bearer admin-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.creator").value(false))
                .andExpect(jsonPath("$.data.canEdit").value(true));

        // SCORER（现场执裁）：canEdit=false
        userMapper.insert(buildUser("user-3", "openid-scorer", true));
        when(authService.verifyToken("scorer-token")).thenReturn("user-3");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer scorer-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantRole").value("SCORER"));

        mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId)
                        .header("Authorization", "Bearer scorer-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canEdit").value(false));

        // 陌生人（登录但无任何授权）：canEdit=false
        userMapper.insert(buildUser("user-4", "openid-stranger", true));
        when(authService.verifyToken("stranger-token")).thenReturn("user-4");
        mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId)
                        .header("Authorization", "Bearer stranger-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canEdit").value(false));

        // 匿名（无登录态）：canEdit=false
        mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canEdit").value(false));

        // 归档赛事：连创建者也只读，canEdit=false
        Tournament tournament = tournamentMapper.selectById(tournamentId);
        tournament.setArchived(true);
        tournamentMapper.updateById(tournament);

        mockMvc.perform(get("/api/v1/tournaments/{id}/teams", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canEdit").value(false));
    }

    @Test
    void createTournament_shouldRejectIncompleteProfile() throws Exception {
        userMapper.insert(buildUser("user-2", "openid-user-2", false));
        when(authService.verifyToken(anyString())).thenReturn("user-2");

        mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 0,
                                  "name": "未完善资料测试赛",
                                  "location": "测试馆",
                                  "players": [
                                    {"name": "选手A", "seed": 1},
                                    {"name": "选手B", "seed": 2}
                                  ],
                                  "rule": {
                                    "bestOf": 3,
                                    "gamesToWin": 2,
                                    "pointsToWin": 21,
                                    "enableDeuce": true,
                                    "capPoint": 30
                                  }
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("请先完善资料后再操作"));
    }

    @Test
    void favoriteTournament_shouldRejectIncompleteProfile() throws Exception {
        userMapper.insert(buildUser("user-2", "openid-user-2", false));

        Tournament tournament = new Tournament();
        tournament.setId("t-favorite-1");
        tournament.setName("收藏测试赛");
        tournament.setLocation("测试馆");
        tournament.setStatus(1);
        tournament.setSportType(0);
        tournament.setTournamentType(0);
        tournament.setCurrentStage(1);
        tournament.setKnockoutGenerated(true);
        tournament.setBestOf(3);
        tournament.setGamesToWin(2);
        tournament.setPointsToWin(21);
        tournament.setEnableDeuce(true);
        tournament.setCapPoint(30);
        tournament.setCreatorUserId("user-1");
        tournament.setFavoriteCount(0);
        tournamentMapper.insert(tournament);
        insertDefaultDivision(tournament);

        when(authService.verifyToken(anyString())).thenReturn("user-2");

        mockMvc.perform(post("/api/v1/tournaments/t-favorite-1/favorite")
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("请先完善资料后再操作"));
    }

    @Test
    void generateKnockout_whenSingleGroupTakesTwo_shouldFallbackToSameGroupPairing() throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 0,
                                  "name": "single group",
                                  "location": "court",
                                  "tournamentType": 1,
                                  "knockoutSlots": 2,
                                  "qualifiersPerGroup": 2,
                                  "players": [
                                    {"name": "A", "seed": 1},
                                    {"name": "B", "seed": 2},
                                    {"name": "C", "seed": 3}
                                  ],
                                  "rule": {
                                    "bestOf": 3,
                                    "gamesToWin": 2,
                                    "pointsToWin": 21,
                                    "enableDeuce": true,
                                    "capPoint": 30
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String tournamentId = objectMapper.readTree(response).path("data").path("tournamentId").asText();
        List<MatchRecord> groupMatches = matchRecordMapper.selectList(
                new QueryWrapper<MatchRecord>()
                        .eq("tournament_id", tournamentId)
                        .eq("stage_type", 0)
                        .orderByAsc("match_index")
        );
        assertEquals(3, groupMatches.size());

        for (MatchRecord match : groupMatches) {
            finishGroupMatchRecord(match, match.getLeftPlayerId());
        }

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        List<MatchRecord> knockoutMatches = matchRecordMapper.selectList(
                new QueryWrapper<MatchRecord>()
                        .eq("tournament_id", tournamentId)
                        .eq("stage_type", 1)
        );
        Tournament tournament = tournamentMapper.selectById(tournamentId);
        assertEquals(1, knockoutMatches.size());
        assertEquals(1, tournament.getCurrentStage());
        assertEquals(Boolean.TRUE, tournament.getKnockoutGenerated());
    }

    @Test
    void groupStandings_whenTwoWayTieCrossesQualificationLine_shouldUseHeadToHead() throws Exception {
        String tournamentId = createBadmintonGroupTournament(8, 2, 1);
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        List<Player> groupTwo = loadGroupPlayers(tournamentId, 2);

        finishGroupWithTwoWayTopTie(tournamentId, 1, groupOne);
        finishGroupNormally(tournamentId, 2, groupTwo);

        mockMvc.perform(get("/api/v1/tournaments/{id}/group-standings", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.hasUnresolvedTie").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[0].playerId").value(groupOne.get(0).getId()))
                .andExpect(jsonPath("$.data.groups[0].standings[0].qualified").value(true));

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void rankingConfig_shouldPersistCustomPriorityBeforeGroupMatchesFinish() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1);

        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priorities":["NET_POINTS","MATCH_WINS"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.priorities[0]").value("NET_POINTS"))
                .andExpect(jsonPath("$.data.priorities[1]").value("MATCH_WINS"))
                .andExpect(jsonPath("$.data.priorities.length()").value(2))
                .andExpect(jsonPath("$.data.locked").value(false));

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.priorities[0]").value("NET_POINTS"))
                .andExpect(jsonPath("$.data.priorities[1]").value("MATCH_WINS"));
    }

    @Test
    void rankingConfig_whenTemplateOnly_shouldExpandPresetTemplate() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1);

        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"template":"CAMPUS_VOLLEYBALL"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.template").value("CAMPUS_VOLLEYBALL"))
                .andExpect(jsonPath("$.data.priorities[0]").value("MATCH_WINS"))
                .andExpect(jsonPath("$.data.priorities[1]").value("NET_GAMES"))
                .andExpect(jsonPath("$.data.priorities[2]").value("NET_POINTS"))
                .andExpect(jsonPath("$.data.pointsSystemEnabled").value(false))
                .andExpect(jsonPath("$.data.mathType").value("DIFFERENCE"))
                .andExpect(jsonPath("$.data.twoWayTieH2HFirst").value(false))
                .andExpect(jsonPath("$.data.withdrawPolicy").value("FORFEIT_SINGLE"));
    }

    @Test
    void createTournament_withBadmintonCommonRankingTemplate_shouldUseNetGamesAndPointRate() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, null, "BADMINTON_COMMON_1");

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.template").value("BADMINTON_COMMON_1"))
                .andExpect(jsonPath("$.data.priorities[0]").value("MATCH_WINS"))
                .andExpect(jsonPath("$.data.priorities[1]").value("NET_GAMES"))
                .andExpect(jsonPath("$.data.priorities[2]").value("POINT_WIN_RATE"))
                .andExpect(jsonPath("$.data.priorities.length()").value(3))
                .andExpect(jsonPath("$.data.pointsSystemEnabled").value(false))
                .andExpect(jsonPath("$.data.mathType").value("DIFFERENCE"))
                .andExpect(jsonPath("$.data.withdrawPolicy").value("DELETE_ALL"));
    }

    @Test
    void createTournament_withBadmintonTeamCommonRankingTemplate_shouldPersistTemplateConfig() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, null, "BADMINTON_TEAM_COMMON_1");

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.template").value("BADMINTON_TEAM_COMMON_1"))
                .andExpect(jsonPath("$.data.priorities[0]").value("MATCH_WINS"))
                .andExpect(jsonPath("$.data.priorities[1]").value("HEAD_TO_HEAD"))
                .andExpect(jsonPath("$.data.priorities[2]").value("TEAM_ITEM_NET_WINS"))
                .andExpect(jsonPath("$.data.priorities[3]").value("TEAM_CHILD_NET_GAMES"))
                .andExpect(jsonPath("$.data.priorities[4]").value("TEAM_CHILD_NET_POINTS"))
                .andExpect(jsonPath("$.data.pointsSystemEnabled").value(false))
                .andExpect(jsonPath("$.data.mathType").value("DIFFERENCE"))
                .andExpect(jsonPath("$.data.withdrawPolicy").value("DELETE_ALL"));
    }

    @Test
    void createTournament_withVolleyballStandardRankingTemplate_shouldPersistFivbConfig() throws Exception {
        String tournamentId = createVolleyballGroupTournament("FIVB_VOLLEYBALL");

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.template").value("FIVB_VOLLEYBALL"))
                .andExpect(jsonPath("$.data.priorities[0]").value("MATCH_WINS"))
                .andExpect(jsonPath("$.data.priorities[1]").value("MATCH_POINTS"))
                .andExpect(jsonPath("$.data.priorities[2]").value("GAME_WIN_RATE"))
                .andExpect(jsonPath("$.data.priorities[3]").value("POINT_WIN_RATE"))
                .andExpect(jsonPath("$.data.pointsSystemEnabled").value(true))
                .andExpect(jsonPath("$.data.mathType").value("RATIO"));
    }

    @Test
    void createTournament_withVolleyballCommonRankingTemplate_shouldUseWinGameAndPointRate() throws Exception {
        String tournamentId = createVolleyballGroupTournament("VOLLEYBALL_COMMON_1");

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.template").value("VOLLEYBALL_COMMON_1"))
                .andExpect(jsonPath("$.data.priorities[0]").value("MATCH_WINS"))
                .andExpect(jsonPath("$.data.priorities[1]").value("GAME_WINS"))
                .andExpect(jsonPath("$.data.priorities[2]").value("POINT_WIN_RATE"))
                .andExpect(jsonPath("$.data.priorities.length()").value(3))
                .andExpect(jsonPath("$.data.pointsSystemEnabled").value(false))
                .andExpect(jsonPath("$.data.mathType").value("RATIO"))
                .andExpect(jsonPath("$.data.withdrawPolicy").value("FORFEIT_SINGLE"));
    }

    @Test
    void rankingConfig_shouldExposeWhetherCurrentUserIsCreator() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1);
        userMapper.insert(buildUser("user-2", "openid-user-2", true));
        when(authService.verifyToken("referee-token")).thenReturn("user-2");

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.creator").value(true));

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer referee-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.creator").value(false));
    }

    @Test
    void rankingConfig_whenTemplateAndPrioritiesProvided_shouldSaveAsCustom() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1);

        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"template":"FIVB_VOLLEYBALL","priorities":["MATCH_POINTS","MATCH_WINS"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.template").value("CUSTOM"))
                .andExpect(jsonPath("$.data.priorities[0]").value("MATCH_POINTS"))
                .andExpect(jsonPath("$.data.priorities[1]").value("MATCH_WINS"))
                .andExpect(jsonPath("$.data.priorities[2]").value("POINT_WIN_RATE"))
                .andExpect(jsonPath("$.data.pointsSystemEnabled").value(true))
                .andExpect(jsonPath("$.data.mathType").value("RATIO"));
    }

    @Test
    void rankingConfig_afterGroupMatchFinishedBeforeKnockout_shouldStillAllowUpdate() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1);
        List<Player> players = loadGroupPlayers(tournamentId, 1);
        finishOneGroupMatch(tournamentId, 1, players.get(0).getId(), players.get(1).getId(), players.get(0).getId());

        // 新口径：小组赛已完赛但淘汰赛未生成 → 仍可修改
        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.locked").value(false));

        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priorities":["NET_POINTS"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.locked").value(false))
                .andExpect(jsonPath("$.data.priorities[0]").value("NET_POINTS"));
    }

    @Test
    void rankingConfig_afterKnockoutGenerated_shouldRejectUnlessForced() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1);
        finishAllGroupMatchesWithLeftPlayerWinning(tournamentId);
        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.locked").value(true));

        // 淘汰赛已生成后默认拒绝改排名规则
        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priorities":["NET_POINTS"]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("淘汰赛已生成，排名规则已锁定，不能修改"));

        // force=true 是人工纠错通道：放行并写入 locked_at 留痕
        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priorities":["NET_POINTS"],"force":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.locked").value(true))
                .andExpect(jsonPath("$.data.lockedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.priorities[0]").value("NET_POINTS"));
    }

    @Test
    void rankingConfig_asAdminBeforeKnockoutGenerated_shouldAllowUpdate() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        userMapper.insert(buildUser("user-2", "openid-admin", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"9876543210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantRole").value("ADMIN"));

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.creator").value(false))
                .andExpect(jsonPath("$.data.canUpdate").value(true));

        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priorities":["NET_POINTS"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.priorities[0]").value("NET_POINTS"))
                .andExpect(jsonPath("$.data.canUpdate").value(true));
    }

    @Test
    void rankingConfig_asScorer_shouldReject() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        userMapper.insert(buildUser("user-2", "openid-scorer", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantRole").value("SCORER"));

        mockMvc.perform(get("/api/v1/tournaments/{id}/ranking-config", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canUpdate").value(false));

        // SCORER 仅现场执裁，无排名规则修改权
        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priorities":["NET_POINTS"]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("仅创建者或赛务管理员可操作"));
    }

    @Test
    void groupStandings_whenNoGroupMatchFinished_shouldNotShowQualificationTags() throws Exception {
        String tournamentId = createBadmintonGroupTournament(6, 4, 2);

        mockMvc.perform(get("/api/v1/tournaments/{id}/group-standings", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.hasUnresolvedTie").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[0].displayRankText").value("-"))
                .andExpect(jsonPath("$.data.groups[0].standings[0].qualified").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[0].tieUnresolved").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[1].qualified").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[1].tieUnresolved").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[2].qualified").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[2].tieUnresolved").value(false));
    }

    @Test
    void groupStandings_whenTieBlockCrossesQualificationLineAfterOneMatch_shouldOnlyShowCertainQualifier() throws Exception {
        String tournamentId = createBadmintonGroupTournament(8, 4, 2);
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        Player winner = groupOne.get(0);
        Player opponent = groupOne.get(1);

        finishOneGroupMatch(tournamentId, 1, winner.getId(), opponent.getId(), winner.getId());

        mockMvc.perform(get("/api/v1/tournaments/{id}/group-standings", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.hasUnresolvedTie").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[0].playerId").value(winner.getId()))
                .andExpect(jsonPath("$.data.groups[0].standings[0].displayRankText").value("1"))
                .andExpect(jsonPath("$.data.groups[0].standings[0].qualified").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[0].tieUnresolved").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[1].displayRankText").value("2"))
                .andExpect(jsonPath("$.data.groups[0].standings[1].qualified").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[1].tieUnresolved").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[2].displayRankText").value("2"))
                .andExpect(jsonPath("$.data.groups[0].standings[2].qualified").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[2].tieUnresolved").value(true))
                // 败者已有真实局分（netGames=-2）：不再与未打者同档，独立垫底（改走 finish 前用 /score 无局分，三者曾同档）
                .andExpect(jsonPath("$.data.groups[0].standings[3].displayRankText").value("4"))
                .andExpect(jsonPath("$.data.groups[0].standings[3].qualified").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[3].tieUnresolved").value(false));
    }

    @Test
    void groupStandings_whenAllPlayersTieAcrossQualificationLineAfterMatches_shouldOnlyShowPending() throws Exception {
        String tournamentId = createBadmintonGroupTournament(6, 4, 2);
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        Player first = groupOne.get(0);
        Player second = groupOne.get(1);
        Player third = groupOne.get(2);

        finishOneGroupMatch(tournamentId, 1, first.getId(), second.getId(), first.getId());
        finishOneGroupMatch(tournamentId, 1, second.getId(), third.getId(), second.getId());
        finishOneGroupMatch(tournamentId, 1, third.getId(), first.getId(), third.getId());

        mockMvc.perform(get("/api/v1/tournaments/{id}/group-standings", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.hasUnresolvedTie").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[0].displayRankText").value("1"))
                .andExpect(jsonPath("$.data.groups[0].standings[0].qualified").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[0].tieUnresolved").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[1].displayRankText").value("1"))
                .andExpect(jsonPath("$.data.groups[0].standings[1].qualified").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[1].tieUnresolved").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[2].displayRankText").value("1"))
                .andExpect(jsonPath("$.data.groups[0].standings[2].qualified").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[2].tieUnresolved").value(true));
    }

    @Test
    void groupStandings_whenThreeWayTieCrossesQualificationLine_shouldBlockKnockout() throws Exception {
        String tournamentId = createBadmintonGroupTournament(8, 2, 1);
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        List<Player> groupTwo = loadGroupPlayers(tournamentId, 2);

        finishGroupWithThreeWayTie(tournamentId, 1, groupOne);
        finishGroupNormally(tournamentId, 2, groupTwo);

        mockMvc.perform(get("/api/v1/tournaments/{id}/group-standings", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.hasUnresolvedTie").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[0].tieUnresolved").value(true));

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("小组排名存在未决的同分，请先人工确认出线名单"));
    }

    @Test
    void manualQualificationOverride_shouldResolveTieAndAllowKnockout() throws Exception {
        String tournamentId = createBadmintonGroupTournament(8, 2, 1);
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        List<Player> groupTwo = loadGroupPlayers(tournamentId, 2);

        finishGroupWithThreeWayTie(tournamentId, 1, groupOne);
        finishGroupNormally(tournamentId, 2, groupTwo);

        mockMvc.perform(put("/api/v1/tournaments/{id}/qualification-overrides", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"overrides":[{"groupNo":1,"rankSlot":1,"playerId":"%s"}]}
                                """.formatted(groupOne.get(0).getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(get("/api/v1/tournaments/{id}/group-standings", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasUnresolvedTie").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[0].manualQualified").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[0].qualified").value(true));

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }


    /**
     * 审查 §5.4-⑤：restart 与 finish 共用的 clearQualificationOverridesIfRankingMatch 此前
     * 零集成覆盖——小组赛重开后，该组别的手工出线覆盖必须被整组清空，三向并列恢复"未决"。
     */
    @Test
    void qualificationOverrides_shouldBeClearedWhenGroupMatchRestarted() throws Exception {
        String tournamentId = createBadmintonGroupTournament(8, 2, 1);
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        List<Player> groupTwo = loadGroupPlayers(tournamentId, 2);

        finishGroupWithThreeWayTie(tournamentId, 1, groupOne);
        finishGroupNormally(tournamentId, 2, groupTwo);

        mockMvc.perform(put("/api/v1/tournaments/{id}/qualification-overrides", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"overrides":[{"groupNo":1,"rankSlot":1,"playerId":"%s"}]}
                                """.formatted(groupOne.get(0).getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        assertEquals(1, tournamentQualificationOverrideMapper.selectCount(new QueryWrapper<com.scoring.backend.domain.entity.TournamentQualificationOverride>()));

        MatchRecord anyFinished = loadGroupMatches(tournamentId, 1).get(0);
        mockMvc.perform(put("/api/v1/matches/{id}/restart", anyFinished.getId())
                        .header("Authorization", "Bearer test-token")
                        .with(withMatchLock(matchRecordMapper, anyFinished.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(0, tournamentQualificationOverrideMapper.selectCount(new QueryWrapper<com.scoring.backend.domain.entity.TournamentQualificationOverride>()),
                "restart 必须清空该 division 的全部资格覆盖");
    }

    /**
     * 审查 §5.4-⑤ 负例：清空只针对小组赛/团体子场（stageType 0/2）——淘汰赛场次
     * 完赛后重开，手工资格覆盖必须保留（否则淘汰赛阶段误清出线记录）。
     */
    @Test
    void qualificationOverrides_shouldSurviveKnockoutMatchRestart() throws Exception {
        String tournamentId = createBadmintonGroupTournament(8, 2, 1);
        finishGroupNormally(tournamentId, 1, loadGroupPlayers(tournamentId, 1));
        finishGroupNormally(tournamentId, 2, loadGroupPlayers(tournamentId, 2));

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        MatchRecord knockoutMatch = matchRecordMapper.selectList(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", tournamentId).eq("stage_type", 1)).get(0);

        com.scoring.backend.domain.entity.TournamentQualificationOverride override =
                new com.scoring.backend.domain.entity.TournamentQualificationOverride();
        override.setTournamentId(tournamentId);
        override.setDivisionId(knockoutMatch.getDivisionId());
        override.setGroupNo(1);
        override.setRankSlot(1);
        override.setPlayerId(loadGroupPlayers(tournamentId, 1).get(0).getId());
        override.setOperatorUserId("user-1");
        tournamentQualificationOverrideMapper.insert(override);

        mockMvc.perform(put("/api/v1/matches/{id}/restart", knockoutMatch.getId())
                        .header("Authorization", "Bearer test-token")
                        .with(withMatchLock(matchRecordMapper, knockoutMatch.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals(1, tournamentQualificationOverrideMapper.selectCount(new QueryWrapper<com.scoring.backend.domain.entity.TournamentQualificationOverride>()),
                "淘汰赛的 restart 不得清空资格覆盖");
    }

     /**
      * 审查 §5.4-⑥ 端到端：历史脏数据（0:0 局分退赛、无 gameScores）在 FORFEIT_SINGLE
      * 策略下必须按赛事分制合成 gamesToWin 局干净比分（本例羽毛球 21:0，P3-4 修复前误用排球 25:0），
      * 名次与净胜分自洽，且不再阻塞淘汰赛生成。
      */
    @Test
    void groupStandings_withForfeitSinglePolicy_shouldSynthesizeCleanRetiredMatchForRanking() throws Exception {
        String tournamentId = createBadmintonGroupTournament(6, 2, 1);

        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"template\":\"VOLLEYBALL_COMMON_1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        Player first = groupOne.get(0);
        Player second = groupOne.get(1);
        Player withdrawn = groupOne.get(2);

        // 历史脏数据：0:0 局分完赛 + 退赛标记、无任何小局比分（现行 finish 校验已拒绝新数据，
        // 但存量行仍存在——读模型必须防御）
        String pairKey = pairKey(first.getId(), withdrawn.getId());
        MatchRecord dirty = loadGroupMatches(tournamentId, 1).stream()
                .filter(match -> pairKey.equals(pairKey(match.getLeftPlayerId(), match.getRightPlayerId())))
                .findFirst().orElseThrow();
        String retiredSide = withdrawn.getId().equals(dirty.getLeftPlayerId()) ? "left" : "right";
        MatchRecord dirtyResult = new MatchRecord();
        dirtyResult.setId(dirty.getId());
        dirtyResult.setStatus(2);
        dirtyResult.setWinnerId(first.getId());
        dirtyResult.setLeftGameWins(0);
        dirtyResult.setRightGameWins(0);
        dirtyResult.setScoreDisplay("0:0");
        dirtyResult.setRetiredSide(retiredSide);
        matchRecordMapper.updateById(dirtyResult);

        finishOneGroupMatch(tournamentId, 1, first.getId(), second.getId(), first.getId());
        finishOneGroupMatch(tournamentId, 1, second.getId(), withdrawn.getId(), second.getId());
        finishGroupNormally(tournamentId, 2, loadGroupPlayers(tournamentId, 2));

        mockMvc.perform(get("/api/v1/tournaments/{id}/group-standings", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.allGroupMatchesFinished").value(true))
                .andExpect(jsonPath("$.data.hasUnresolvedTie").value(false))
                 // 退赛合成分：gamesToWin=2 局、每局按赛事分制合成 21:0（P3-4 前硬编码排球 25:0）；正常局 21:15/21:18（胜方两局共 42 分）
                 .andExpect(jsonPath("$.data.groups[0].standings[0].gameWins").value(4))
                 .andExpect(jsonPath("$.data.groups[0].standings[0].pointsFor").value(84))
                 .andExpect(jsonPath("$.data.groups[0].standings[0].pointsAgainst").value(30))
                .andExpect(jsonPath("$.data.groups[0].standings[0].qualified").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[1].playerId").value(second.getId()))
                .andExpect(jsonPath("$.data.groups[0].standings[2].playerId").value(withdrawn.getId()))
                .andExpect(jsonPath("$.data.groups[0].standings[2].gameWins").value(0))
                .andExpect(jsonPath("$.data.groups[0].standings[2].pointsAgainst").value(84));

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }
    @Test
    void manualQualificationOverride_shouldRejectPartialUnresolvedGroups() throws Exception {
        String tournamentId = createBadmintonGroupTournament(16, 4, 1);
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        List<Player> groupTwo = loadGroupPlayers(tournamentId, 2);
        List<Player> groupThree = loadGroupPlayers(tournamentId, 3);
        List<Player> groupFour = loadGroupPlayers(tournamentId, 4);

        finishGroupWithThreeWayTie(tournamentId, 1, groupOne);
        finishGroupWithThreeWayTie(tournamentId, 2, groupTwo);
        finishGroupNormally(tournamentId, 3, groupThree);
        finishGroupNormally(tournamentId, 4, groupFour);

        mockMvc.perform(put("/api/v1/tournaments/{id}/qualification-overrides", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"overrides":[{"groupNo":1,"rankSlot":1,"playerId":"%s"}]}
                                """.formatted(groupOne.get(0).getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("人工出线名单必须覆盖所有存在并列的小组"));
    }

    @Test
    void groupStandings_whenTwoWayTieDoesNotCrossQualificationLine_shouldAllowKnockout() throws Exception {
        String tournamentId = createBadmintonGroupTournament(8, 4, 2);
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        List<Player> groupTwo = loadGroupPlayers(tournamentId, 2);

        finishGroupWithTwoWayTopTie(tournamentId, 1, groupOne);
        finishGroupNormally(tournamentId, 2, groupTwo);

        mockMvc.perform(get("/api/v1/tournaments/{id}/group-standings", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.hasUnresolvedTie").value(false))
                .andExpect(jsonPath("$.data.groups[0].standings[0].qualified").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings[1].qualified").value(true));

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void groupStandings_withBwfDeleteAllWithdrawPolicy_shouldIgnoreWithdrawnPendingMatches() throws Exception {
        String tournamentId = createBadmintonGroupTournament(6, 2, 1);
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        List<Player> groupTwo = loadGroupPlayers(tournamentId, 2);

        mockMvc.perform(put("/api/v1/tournaments/{id}/ranking-config", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"template\":\"BWF_BADMINTON\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        Player first = groupOne.get(0);
        Player second = groupOne.get(1);
        Player withdrawn = groupOne.get(2);
        finishOneGroupMatch(tournamentId, 1, first.getId(), second.getId(), first.getId());
        finishOneGroupMatchByRetirement(tournamentId, 1, first.getId(), withdrawn.getId(), first.getId(), withdrawn.getId());
        finishGroupNormally(tournamentId, 2, groupTwo);

        mockMvc.perform(get("/api/v1/tournaments/{id}/group-standings", tournamentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.allGroupMatchesFinished").value(true))
                .andExpect(jsonPath("$.data.groups[0].standings.length()").value(2))
                .andExpect(jsonPath("$.data.groups[0].standings[0].playerId").value(first.getId()));

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void generateKnockout_asAdminReferee_shouldSucceed() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        finishAllGroupMatchesWithLeftPlayerWinning(tournamentId);

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"9876543210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.granted").value(true))
                .andExpect(jsonPath("$.data.grantRole").value("ADMIN"));

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        Tournament tournament = tournamentMapper.selectById(tournamentId);
        List<MatchRecord> knockoutMatches = matchRecordMapper.selectList(
                new QueryWrapper<MatchRecord>()
                        .eq("tournament_id", tournamentId)
                        .eq("stage_type", 1)
        );
        assertEquals(Boolean.TRUE, tournament.getKnockoutGenerated());
        assertEquals(1, tournament.getCurrentStage());
        assertEquals(1, knockoutMatches.size());
    }

    @Test
    void generateKnockout_asScorerReferee_shouldReject() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        finishAllGroupMatchesWithLeftPlayerWinning(tournamentId);

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantRole").value("SCORER"));

        // 双级口令模型：SCORER（现场执裁）无排签权，仅创建者或 ADMIN 可生成淘汰赛
        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("只有创建者或赛务管理员可以生成淘汰赛"));
    }

    @Test
    void previewKnockout_shouldNotPersistBracket() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        finishAllGroupMatchesWithLeftPlayerWinning(tournamentId);

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"9876543210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(post("/api/v1/tournaments/{id}/knockout-preview", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.knockoutSlots").value(2))
                .andExpect(jsonPath("$.data.matches").isArray())
                .andExpect(jsonPath("$.data.matches.length()").value(1))
                .andExpect(jsonPath("$.data.matches[0].slotIndex").value(0));

        Tournament tournament = tournamentMapper.selectById(tournamentId);
        List<MatchRecord> knockoutMatches = matchRecordMapper.selectList(
                new QueryWrapper<MatchRecord>()
                        .eq("tournament_id", tournamentId)
                        .eq("stage_type", 1)
        );
        assertEquals(Boolean.FALSE, tournament.getKnockoutGenerated());
        assertEquals(0, knockoutMatches.size());
    }

    @Test
    void generateKnockout_withCustomSlots_shouldRespectClientOrder() throws Exception {
        String tournamentId = createBadmintonGroupTournament(8, 4, 2, "1234567890", null, "9876543210");
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        List<Player> groupTwo = loadGroupPlayers(tournamentId, 2);
        finishGroupNormally(tournamentId, 1, groupOne);
        finishGroupNormally(tournamentId, 2, groupTwo);

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"9876543210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        String previewResponse = mockMvc.perform(post("/api/v1/tournaments/{id}/knockout-preview", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode previewMatches = objectMapper.readTree(previewResponse).path("data").path("matches");
        assertEquals(2, previewMatches.size());

        String firstLeft = previewMatches.get(0).path("leftPlayer").path("playerId").asText();
        String firstRight = previewMatches.get(0).path("rightPlayer").path("playerId").asText();
        String secondLeft = previewMatches.get(1).path("leftPlayer").path("playerId").asText();
        String secondRight = previewMatches.get(1).path("rightPlayer").path("playerId").asText();

        Map<String, Object> request = new HashMap<>();
        request.put("generationMode", "MANUAL");
        request.put("slots", List.of(firstLeft, secondRight, secondLeft, firstRight));

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        List<MatchRecord> knockoutMatches = matchRecordMapper.selectList(
                new QueryWrapper<MatchRecord>()
                        .eq("tournament_id", tournamentId)
                        .eq("stage_type", 1)
                        .orderByAsc("round_num", "match_index")
        );
        assertEquals(firstLeft, knockoutMatches.get(0).getLeftPlayerId());
        assertEquals(secondRight, knockoutMatches.get(0).getRightPlayerId());
        assertEquals(secondLeft, knockoutMatches.get(1).getLeftPlayerId());
        assertEquals(firstRight, knockoutMatches.get(1).getRightPlayerId());
    }

    /**
     * 2026-11-20 生产混沌冒烟 F1：手动排签三条拒绝文案原为英文（F2b 中文化口径遗漏），
     * 现断言中文文案；末格为合法排列对照，证明用例有区分度（测试策略 §10.2）。
     */
    @Test
    void generateKnockout_withInvalidSlots_shouldRejectWithChineseMessages() throws Exception {
        String tournamentId = createBadmintonGroupTournament(8, 4, 2, "1234567890", null, "9876543210");
        List<Player> groupOne = loadGroupPlayers(tournamentId, 1);
        List<Player> groupTwo = loadGroupPlayers(tournamentId, 2);
        finishGroupNormally(tournamentId, 1, groupOne);
        finishGroupNormally(tournamentId, 2, groupTwo);

        String previewResponse = mockMvc.perform(post("/api/v1/tournaments/{id}/knockout-preview", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode previewMatches = objectMapper.readTree(previewResponse).path("data").path("matches");
        assertEquals(2, previewMatches.size());
        String firstLeft = previewMatches.get(0).path("leftPlayer").path("playerId").asText();
        String firstRight = previewMatches.get(0).path("rightPlayer").path("playerId").asText();
        String secondLeft = previewMatches.get(1).path("leftPlayer").path("playerId").asText();
        String secondRight = previewMatches.get(1).path("rightPlayer").path("playerId").asText();
        List<String> qualifiers = List.of(firstLeft, firstRight, secondLeft, secondRight);
        String outsider = groupOne.stream().map(Player::getId)
                .filter(id -> !qualifiers.contains(id))
                .findFirst().orElseThrow();

        // 数量不符
        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("slots", List.of(firstLeft, secondRight, secondLeft)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("手动签位数量与淘汰赛签位数不一致"));
        // 重复选手
        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("slots", List.of(firstLeft, firstLeft, secondLeft, firstRight)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("手动签位存在重复选手"));
        // 换人（集合不等）
        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("slots", List.of(outsider, secondRight, secondLeft, firstRight)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("手动签位必须与晋级者集合一致，只能调整位置不能换人"));
        // 对照格：合法排列仍成功
        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("slots", List.of(firstLeft, secondRight, secondLeft, firstRight)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void generateKnockout_asNonCreatorNonReferee_shouldReject() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890");
        finishAllGroupMatchesWithLeftPlayerWinning(tournamentId);

        userMapper.insert(buildUser("user-3", "openid-stranger", true));
        when(authService.verifyToken(anyString())).thenReturn("user-3");

        mockMvc.perform(post("/api/v1/tournaments/{id}/generate-knockout", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("只有创建者或赛务管理员可以生成淘汰赛"));
    }

    @Test
    void divisionLive_requiresCreatorOrAdminAndReturnsOnlySafeLiveSummary() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        String otherTournamentId = createBadmintonGroupTournament(4, 2, 1);
        String divisionId = tournamentDivisionMapper.selectList(new QueryWrapper<com.scoring.backend.domain.entity.TournamentDivision>()
                .eq("tournament_id", tournamentId)).get(0).getId();
        String otherDivisionId = tournamentDivisionMapper.selectList(new QueryWrapper<com.scoring.backend.domain.entity.TournamentDivision>()
                .eq("tournament_id", otherTournamentId)).get(0).getId();
        MatchRecord match = matchRecordMapper.selectList(new QueryWrapper<MatchRecord>().eq("division_id", divisionId)
                .isNotNull("left_player_id").isNotNull("right_player_id")).get(0);

        userMapper.insert(buildUser("user-2", "openid-admin", true));
        userMapper.insert(buildUser("user-3", "openid-scorer", true));
        userMapper.insert(buildUser("user-4", "openid-stranger", true));
        when(authService.verifyToken("admin-live-token")).thenReturn("user-2");
        when(authService.verifyToken("scorer-live-token")).thenReturn("user-3");
        when(authService.verifyToken("stranger-live-token")).thenReturn("user-4");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer admin-live-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"9876543210\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer scorer-live-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"1234567890\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/matches/{id}/lock", match.getId())
                        .header("Authorization", "Bearer admin-live-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lockToken\":\"secret-lock-token\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.success").value(true));
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live", tournamentId, divisionId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matches[0].locked").value(true))
                .andExpect(jsonPath("$.data.matches[0].hasScored").value(false))
                .andExpect(jsonPath("$.data.matches[0].leftScore").doesNotExist());

        saveLiveSnapshot(match.getId(), 1, "score", 1);

        String liveJson = mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live", tournamentId, divisionId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.matches[0].matchId").value(match.getId()))
                .andExpect(jsonPath("$.data.fixtures[0].leftName").isNotEmpty())
                .andExpect(jsonPath("$.data.fixtures[0].rightName").isNotEmpty())
                .andExpect(jsonPath("$.data.fixtures[0].finished").value(false))
                .andExpect(jsonPath("$.data.matches[0].locked").value(true))
                .andExpect(jsonPath("$.data.matches[0].refereeName").value("user-2"))
                .andExpect(jsonPath("$.data.matches[0].hasScored").value(true))
                .andExpect(jsonPath("$.data.matches[0].leftScore").value(1))
                .andExpect(jsonPath("$.data.matches[0].rightScore").value(0))
                .andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertFalse(liveJson.contains("secret-lock-token"));
        org.junit.jupiter.api.Assertions.assertFalse(liveJson.contains("lockedByUserId"));
        org.junit.jupiter.api.Assertions.assertFalse(liveJson.contains("lockToken"));
        org.junit.jupiter.api.Assertions.assertFalse(liveJson.contains("raw-event-secret"));

        saveLiveSnapshot(match.getId(), 2, "undo", 0);
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live", tournamentId, divisionId)
                        .header("Authorization", "Bearer admin-live-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matches[0].hasScored").value(true))
                .andExpect(jsonPath("$.data.matches[0].leftScore").value(0));
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live", tournamentId, divisionId)
                        .header("Authorization", "Bearer scorer-live-token"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live", tournamentId, divisionId)
                        .header("Authorization", "Bearer stranger-live-token"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live", tournamentId, otherDivisionId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/matches/{id}/release", match.getId())
                        .header("Authorization", "Bearer admin-live-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"lockToken\":\"secret-lock-token\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live", tournamentId, divisionId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.matches[0].hasScored").value(true))
                .andExpect(jsonPath("$.data.matches[0].locked").value(false))
                .andExpect(jsonPath("$.data.matches[0].refereeName").doesNotExist());

        Tournament archived = tournamentMapper.selectById(tournamentId);
        archived.setArchived(true);
        tournamentMapper.updateById(archived);
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live", tournamentId, divisionId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isConflict());
    }

    private void saveLiveSnapshot(String matchId, int seq, String reason, int leftScore) throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of("reason", reason, "privateMarker", "raw-event-secret",
                "runtime", Map.of("leftScore", leftScore, "rightScore", 0, "currentGameNo", 1, "serveSide", "right")));
        var event = Map.of("eventSeq", seq, "eventType", "score_snapshot", "gameNo", 1, "leftScore", leftScore,
                "rightScore", 0, "serveSide", "right", "payloadJson", payload);
        mockMvc.perform(put("/api/v1/matches/{id}/events", matchId)
                        .header("Authorization", "Bearer admin-live-token")
                        .header("X-Match-Lock-Token", "secret-lock-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("events", List.of(event)))))
                .andExpect(status().isOk());
    }

    private String createBadmintonGroupTournament(int playerCount, int knockoutSlots, int qualifiersPerGroup) throws Exception {
        return createBadmintonGroupTournament(playerCount, knockoutSlots, qualifiersPerGroup, null);
    }

    private String createBadmintonGroupTournament(int playerCount, int knockoutSlots, int qualifiersPerGroup, String refereePassword) throws Exception {
        return createBadmintonGroupTournament(playerCount, knockoutSlots, qualifiersPerGroup, refereePassword, null, null);
    }

    private String createBadmintonGroupTournament(int playerCount,
                                                 int knockoutSlots,
                                                 int qualifiersPerGroup,
                                                 String refereePassword,
                                                 String rankingTemplate) throws Exception {
        return createBadmintonGroupTournament(playerCount, knockoutSlots, qualifiersPerGroup,
                refereePassword, rankingTemplate, null);
    }

    private String createBadmintonGroupTournament(int playerCount,
                                                 int knockoutSlots,
                                                 int qualifiersPerGroup,
                                                 String refereePassword,
                                                 String rankingTemplate,
                                                 String adminRefereePassword) throws Exception {
        List<Map<String, Object>> players = new ArrayList<>();
        for (int i = 1; i <= playerCount; i++) {
            Map<String, Object> player = new HashMap<>();
            player.put("name", "P" + i);
            player.put("seed", i);
            players.add(player);
        }

        Map<String, Object> rule = new HashMap<>();
        rule.put("bestOf", 3);
        rule.put("gamesToWin", 2);
        rule.put("pointsToWin", 21);
        rule.put("enableDeuce", true);
        rule.put("capPoint", 30);

        Map<String, Object> request = new HashMap<>();
        request.put("sportType", 0);
        request.put("name", "tie boundary");
        request.put("location", "court");
        request.put("tournamentType", 1);
        request.put("knockoutSlots", knockoutSlots);
        request.put("qualifiersPerGroup", qualifiersPerGroup);
        if (refereePassword != null) {
            request.put("refereePassword", refereePassword);
        }
        if (adminRefereePassword != null) {
            request.put("adminRefereePassword", adminRefereePassword);
        }
        if (rankingTemplate != null) {
            request.put("rankingTemplate", rankingTemplate);
        }
        request.put("players", players);
        request.put("rule", rule);

        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).path("data").path("tournamentId").asText();
    }

    private String createVolleyballGroupTournament(String rankingTemplate) throws Exception {
        List<Map<String, Object>> teams = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            List<Map<String, Object>> members = new ArrayList<>();
            for (int j = 1; j <= 6; j++) {
                Map<String, Object> member = new HashMap<>();
                member.put("name", "T" + i + "P" + j);
                member.put("jerseyNumber", j);
                member.put("captain", j == 1);
                members.add(member);
            }
            Map<String, Object> team = new HashMap<>();
            team.put("name", "T" + i);
            team.put("members", members);
            teams.add(team);
        }

        Map<String, Object> request = new HashMap<>();
        request.put("sportType", 1);
        request.put("name", "volleyball ranking");
        request.put("location", "gym");
        request.put("tournamentType", 1);
        request.put("knockoutSlots", 2);
        request.put("qualifiersPerGroup", 1);
        request.put("rankingTemplate", rankingTemplate);
        request.put("players", List.of());
        request.put("teams", teams);
        request.put("rule", Map.of("bestOf", 3, "gamesToWin", 2));

        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).path("data").path("tournamentId").asText();
    }

    private void finishAllGroupMatchesWithLeftPlayerWinning(String tournamentId) throws Exception {
        List<MatchRecord> groupMatches = matchRecordMapper.selectList(
                new QueryWrapper<MatchRecord>()
                        .eq("tournament_id", tournamentId)
                        .eq("stage_type", 0)
                        .orderByAsc("match_index")
        );
        for (MatchRecord match : groupMatches) {
            finishGroupMatchRecord(match, match.getLeftPlayerId());
        }
    }

    private List<Player> loadGroupPlayers(String tournamentId, int groupNo) {
        return playerMapper.selectList(
                        new QueryWrapper<Player>()
                                .eq("tournament_id", tournamentId)
                                .eq("group_no", groupNo)
                ).stream()
                .sorted(Comparator.comparing(Player::getGroupPosition))
                .toList();
    }

    private List<MatchRecord> loadGroupMatches(String tournamentId, int groupNo) {
        return matchRecordMapper.selectList(
                new QueryWrapper<MatchRecord>()
                        .eq("tournament_id", tournamentId)
                        .eq("stage_type", 0)
                        .eq("group_no", groupNo)
        );
    }

    private void finishGroupWithTwoWayTopTie(String tournamentId, int groupNo, List<Player> players) throws Exception {
        Player first = players.get(0);
        Player second = players.get(1);
        Player third = players.get(2);
        Player fourth = players.get(3);

        Map<String, String> winners = new HashMap<>();
        winners.put(pairKey(first.getId(), second.getId()), first.getId());
        winners.put(pairKey(third.getId(), first.getId()), third.getId());
        winners.put(pairKey(first.getId(), fourth.getId()), first.getId());
        winners.put(pairKey(second.getId(), third.getId()), second.getId());
        winners.put(pairKey(second.getId(), fourth.getId()), second.getId());
        winners.put(pairKey(fourth.getId(), third.getId()), fourth.getId());
        finishGroup(tournamentId, groupNo, winners);
    }

    private void finishGroupWithThreeWayTie(String tournamentId, int groupNo, List<Player> players) throws Exception {
        Player first = players.get(0);
        Player second = players.get(1);
        Player third = players.get(2);
        Player fourth = players.get(3);

        Map<String, String> winners = new HashMap<>();
        winners.put(pairKey(first.getId(), second.getId()), first.getId());
        winners.put(pairKey(second.getId(), third.getId()), second.getId());
        winners.put(pairKey(third.getId(), first.getId()), third.getId());
        winners.put(pairKey(first.getId(), fourth.getId()), first.getId());
        winners.put(pairKey(second.getId(), fourth.getId()), second.getId());
        winners.put(pairKey(third.getId(), fourth.getId()), third.getId());
        finishGroup(tournamentId, groupNo, winners);
    }

    private void finishGroupNormally(String tournamentId, int groupNo, List<Player> players) throws Exception {
        Map<String, String> winners = new HashMap<>();
        for (int i = 0; i < players.size(); i++) {
            for (int j = i + 1; j < players.size(); j++) {
                winners.put(pairKey(players.get(i).getId(), players.get(j).getId()), players.get(i).getId());
            }
        }
        finishGroup(tournamentId, groupNo, winners);
    }

    private void finishGroup(String tournamentId, int groupNo, Map<String, String> winners) throws Exception {
        for (MatchRecord match : loadGroupMatches(tournamentId, groupNo)) {
            String winnerId = winners.get(pairKey(match.getLeftPlayerId(), match.getRightPlayerId()));
            assertNotNull(winnerId);
            finishGroupMatchRecord(match, winnerId);
        }
    }

    private void finishOneGroupMatch(String tournamentId, int groupNo, String firstPlayerId, String secondPlayerId, String winnerId) throws Exception {
        String targetPairKey = pairKey(firstPlayerId, secondPlayerId);
        MatchRecord target = loadGroupMatches(tournamentId, groupNo).stream()
                .filter(match -> targetPairKey.equals(pairKey(match.getLeftPlayerId(), match.getRightPlayerId())))
                .findFirst()
                .orElseThrow();
        finishGroupMatchRecord(target, winnerId);
    }

    // /score 旁路下线后统一改走 finish：由 winnerId 推出 winnerSide，胜者 2:0（21:15、21:18）
    private void finishGroupMatchRecord(MatchRecord match, String winnerId) throws Exception {
        String winnerSide = winnerId.equals(match.getLeftPlayerId()) ? "left" : "right";
        int leftGameWins = "left".equals(winnerSide) ? 2 : 0;
        int rightGameWins = "right".equals(winnerSide) ? 2 : 0;
        mockMvc.perform(put("/api/v1/matches/{id}/finish", match.getId())
                        .header("Authorization", "Bearer test-token")
                        .with(withMatchLock(matchRecordMapper, match.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(finishBody(winnerSide, leftGameWins, rightGameWins)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    private String finishBody(String winnerSide, int leftGameWins, int rightGameWins) {
        StringBuilder gameScores = new StringBuilder();
        for (int i = 1; i <= leftGameWins; i++) {
            gameScores.append(gameScores.isEmpty() ? "" : ",")
                    .append("{\"gameNo\":%d,\"leftScore\":21,\"rightScore\":15,\"winnerSide\":\"left\"}".formatted(i));
        }
        for (int i = 1; i <= rightGameWins; i++) {
            gameScores.append(gameScores.isEmpty() ? "" : ",")
                    .append("{\"gameNo\":%d,\"leftScore\":15,\"rightScore\":21,\"winnerSide\":\"right\"}"
                            .formatted(leftGameWins + i));
        }
        return """
                {
                  "winnerSide": "%s",
                  "leftScore": %d,
                  "rightScore": %d,
                  "leftGameWins": %d,
                  "rightGameWins": %d,
                  "gameScores": [%s]
                }
                """.formatted(winnerSide, leftGameWins, rightGameWins, leftGameWins, rightGameWins, gameScores);
    }

    private void finishOneGroupMatchByRetirement(String tournamentId,
                                                 int groupNo,
                                                 String firstPlayerId,
                                                 String secondPlayerId,
                                                 String winnerId,
                                                 String retiredPlayerId) throws Exception {
        String targetPairKey = pairKey(firstPlayerId, secondPlayerId);
        MatchRecord target = loadGroupMatches(tournamentId, groupNo).stream()
                .filter(match -> targetPairKey.equals(pairKey(match.getLeftPlayerId(), match.getRightPlayerId())))
                .findFirst()
                .orElseThrow();

        String winnerSide = winnerId.equals(target.getLeftPlayerId()) ? "left" : "right";
        String retiredSide = retiredPlayerId.equals(target.getLeftPlayerId()) ? "left" : "right";
        int leftGameWins = "left".equals(winnerSide) ? 2 : 0;
        int rightGameWins = "right".equals(winnerSide) ? 2 : 0;
        mockMvc.perform(put("/api/v1/matches/{id}/finish", target.getId())
                        .header("Authorization", "Bearer test-token")
                        .with(withMatchLock(matchRecordMapper, target.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "winnerSide": "%s",
                                  "leftScore": %d,
                                  "rightScore": %d,
                                  "leftGameWins": %d,
                                  "rightGameWins": %d,
                                  "retiredSide": "%s"
                                }
                                """.formatted(winnerSide, leftGameWins, rightGameWins,
                                leftGameWins, rightGameWins, retiredSide)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    private String pairKey(String left, String right) {
        return left.compareTo(right) < 0 ? left + ":" + right : right + ":" + left;
    }

    // ======================== 裁判密码流程测试 ========================

    @Test
    void createTournament_withRefereePassword_shouldPersistPassword() throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 0,
                                  "name": "设置密码测试赛",
                                  "location": "测试馆",
                                  "players": [
                                    {"name": "选手A", "seed": 1},
                                    {"name": "选手B", "seed": 2}
                                  ],
                                  "refereePassword": "1234567890",
                                  "rule": {
                                    "bestOf": 3,
                                    "gamesToWin": 2,
                                    "pointsToWin": 21,
                                    "enableDeuce": true,
                                    "capPoint": 30
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tournamentId").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String tournamentId = objectMapper.readTree(response).path("data").path("tournamentId").asText();
        assertNotNull(tournamentId);
    }

    @Test
    void createTournament_withInvalidPassword_shouldReject() throws Exception {
        // 不足8位数字
        mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 0,
                                  "name": "非法密码测试赛",
                                  "location": "测试馆",
                                  "players": [
                                    {"name": "选手A", "seed": 1},
                                    {"name": "选手B", "seed": 2}
                                  ],
                                  "refereePassword": "12345",
                                  "rule": {
                                    "bestOf": 3,
                                    "gamesToWin": 2,
                                    "pointsToWin": 21,
                                    "enableDeuce": true,
                                    "capPoint": 30
                                  }
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("裁判密码必须不少于8位数字"));
    }

    @Test
    void refereeAuth_withCorrectPassword_shouldGrantAccess() throws Exception {
        // 创建者(user-1)创建赛事并设密码
        String tournamentId = createTournamentWithPassword("1234567890");

        // 裁判(user-2)验证密码
        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");

        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.granted").value(true));
    }

    @Test
    void refereeAuth_withAllZeroPassword_shouldGrantAccess() throws Exception {
        String tournamentId = createTournamentWithPassword("0000000000");

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");

        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"0000000000\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.granted").value(true));
    }

    @Test
    void refereeAuth_withWrongPassword_shouldReject() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");

        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"99999999\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("裁判密码错误"));
    }

    @Test
    void refereeAuth_withoutPasswordSet_shouldReject() throws Exception {
        // 创建赛事时不设密码
        String tournamentId = createVolleyballTournament();

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");

        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("该赛事未设置裁判密码"));
    }

    @Test
    void listReferees_asCreator_shouldReturnList() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        // 裁判(user-2)先验证
        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        // 创建者查看裁判列表
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        mockMvc.perform(get("/api/v1/tournaments/{id}/referees", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].userId").value("user-2"));
    }

    /**
     * 创建者用口令认证后也会落一条自己的授权行，但创建者不应出现在裁判名单中。
     */
    @Test
    void listReferees_creatorAuthenticatedByPassword_shouldBeFilteredFromList() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        // 创建者(user-1)先用现场执裁口令认证，为自己落一条授权行
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.granted").value(true));

        // 裁判(user-2)认证
        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        // 创建者查看名单：不含创建者本人（user-1），仅剩 user-2
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        mockMvc.perform(get("/api/v1/tournaments/{id}/referees", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].userId").value("user-2"));
    }

    @Test
    void listReferees_asNonCreatorNonReferee_shouldReject() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        userMapper.insert(buildUser("user-3", "openid-stranger", true));
        when(authService.verifyToken(anyString())).thenReturn("user-3");

        mockMvc.perform(get("/api/v1/tournaments/{id}/referees", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("仅创建者或赛务管理员可查看"));
    }

    /**
     * 双级口令模型：裁判名单分级可见，普通执裁裁判（SCORER）不可查看。
     */
    @Test
    void listReferees_asScorerReferee_shouldReject() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantRole").value("SCORER"));

        mockMvc.perform(get("/api/v1/tournaments/{id}/referees", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("仅创建者或赛务管理员可查看"));
    }

    /**
     * 双级口令模型：SCORER 在原地补输赛务编排密码后晋升为 ADMIN，可查看名单；
     * 但名单按角色分级，ADMIN 仅能看到现场执裁（SCORER）名单，故此处为空。
     */
    @Test
    void listReferees_afterScorerPromotedToAdmin_shouldReturnScorerOnlyList() throws Exception {
        // 通过创建接口落库两级密码（refereePassword + adminRefereePassword）
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"))
                .andExpect(jsonPath("$.data.grantRole").value("SCORER"));

        // 补输编排密码 → 原地晋升 ADMIN
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"9876543210\"}"))
                .andExpect(jsonPath("$.data.grantRole").value("ADMIN"));

        mockMvc.perform(get("/api/v1/tournaments/{id}/referees", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void removeReferee_asCreator_shouldSucceed() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        // 裁判(user-2)先验证
        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        // 创建者移除裁判
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/v1/tournaments/{id}/referees/user-2", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // 验证列表为空
        mockMvc.perform(get("/api/v1/tournaments/{id}/referees", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    void removeReferee_asReferee_shouldReject() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        // 两个裁判
        userMapper.insert(buildUser("user-2", "openid-referee-2", true));
        userMapper.insert(buildUser("user-3", "openid-referee-3", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));
        when(authService.verifyToken(anyString())).thenReturn("user-3");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        // user-3(裁判)试图移除user-2(另一个裁判)
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/v1/tournaments/{id}/referees/user-2", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("仅创建者或赛务管理员可移除裁判"));
    }

    @Test
    void updateRefereePassword_asCreator_shouldSucceed() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        // 修改密码
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-password", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"0987654321\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // 旧密码失效
        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 新密码有效
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"0987654321\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.granted").value(true));
    }

    @Test
    void updateRefereePassword_asReferee_shouldReject() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        // 裁判不能改密码
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-password", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1111111111\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("只有创建者可以修改裁判密码"));
    }

    @Test
    void matchOperations_byReferee_shouldSucceed() throws Exception {
        // 创建排球赛事带密码
        String tournamentId = createTournamentWithPassword("1234567890");

        // 裁判验证
        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        // 裁判操作比赛: 获取match列表
        mockMvc.perform(get("/api/v1/tournaments/{id}/bracket", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.canOperateMatches").value(true))
                .andExpect(jsonPath("$.data.canManageReferees").value(false))
                .andExpect(jsonPath("$.data.refereeGranted").value(true));

        // 创建者查看: canManageReferees=true
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        mockMvc.perform(get("/api/v1/tournaments/{id}/bracket", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.canOperateMatches").value(true))
                .andExpect(jsonPath("$.data.canManageReferees").value(true));
    }

    @Test
    void refereeAuth_duplicateGrant_shouldBeIdempotent() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");

        // 第一次验证
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        // 第二次验证(幂等)
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.granted").value(true));

        // 裁判列表只有1条
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        mockMvc.perform(get("/api/v1/tournaments/{id}/referees", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
    }

    @Test
    void tournamentDetail_shouldIncludeRefereeAccessFlags() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        // 未授权的陌生人查看详情
        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(get("/api/v1/tournaments/{id}", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.refereeGranted").value(false))
                .andExpect(jsonPath("$.data.canOperateMatches").value(false))
                .andExpect(jsonPath("$.data.canManageReferees").value(false));
    }

    @Test
    void refereesList_afterRemove_cannotOperateMatches() throws Exception {
        String tournamentId = createTournamentWithPassword("1234567890");

        // 裁判验证
        userMapper.insert(buildUser("user-2", "openid-referee", true));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        // 创建者移除裁判
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/v1/tournaments/{id}/referees/user-2", tournamentId)
                .header("Authorization", "Bearer test-token"));

        // 被移除后canOperateMatches=false
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(get("/api/v1/tournaments/{id}/bracket", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canOperateMatches").value(false))
                .andExpect(jsonPath("$.data.refereeGranted").value(false));
    }

    @Test
    void refereeAuth_scorerAndAdmin_shouldExposeDifferentScopes() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        userMapper.insert(buildUser("user-2", "openid-referee-2", true));
        userMapper.insert(buildUser("user-3", "openid-referee-3", true));

        // SCORER 认证：响应不带名单
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"1234567890\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantRole").value("SCORER"))
                .andExpect(jsonPath("$.data.referees.length()").value(0));

        // ADMIN 认证：响应仅带 SCORER 名单（不含 ADMIN 自身）
        when(authService.verifyToken(anyString())).thenReturn("user-3");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\": \"9876543210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantRole").value("ADMIN"))
                .andExpect(jsonPath("$.data.referees.length()").value(1))
                .andExpect(jsonPath("$.data.referees[0].userId").value("user-2"))
                .andExpect(jsonPath("$.data.referees[0].grantRole").value("SCORER"));
    }

    @Test
    void listReferees_asAdmin_shouldSeeScorerOnly() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        userMapper.insert(buildUser("user-2", "openid-referee-2", true));
        userMapper.insert(buildUser("user-3", "openid-referee-3", true));

        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        when(authService.verifyToken(anyString())).thenReturn("user-3");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"9876543210\"}"));

        // ADMIN 仅见 SCORER
        mockMvc.perform(get("/api/v1/tournaments/{id}/referees", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].userId").value("user-2"));

        // 创建者见全量（SCORER + ADMIN）
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        mockMvc.perform(get("/api/v1/tournaments/{id}/referees", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2));
    }

    @Test
    void removeReferee_asAdmin_shouldRemoveScorerAndRevokeAccess() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        userMapper.insert(buildUser("user-2", "openid-referee-2", true));
        userMapper.insert(buildUser("user-3", "openid-referee-3", true));

        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"1234567890\"}"));

        when(authService.verifyToken(anyString())).thenReturn("user-3");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"9876543210\"}"));

        mockMvc.perform(delete("/api/v1/tournaments/{id}/referees/user-2", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // 被移除者失去执裁能力
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(get("/api/v1/tournaments/{id}/bracket", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canOperateMatches").value(false))
                .andExpect(jsonPath("$.data.refereeGranted").value(false));
    }

    @Test
    void removeReferee_asAdmin_attemptAnotherAdmin_shouldReject() throws Exception {
        String tournamentId = createBadmintonGroupTournament(4, 2, 1, "1234567890", null, "9876543210");
        userMapper.insert(buildUser("user-3", "openid-referee-3", true));
        userMapper.insert(buildUser("user-4", "openid-referee-4", true));

        when(authService.verifyToken(anyString())).thenReturn("user-3");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"9876543210\"}"));

        when(authService.verifyToken(anyString())).thenReturn("user-4");
        mockMvc.perform(post("/api/v1/tournaments/{id}/referee-auth", tournamentId)
                .header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"9876543210\"}"));

        when(authService.verifyToken(anyString())).thenReturn("user-3");
        mockMvc.perform(delete("/api/v1/tournaments/{id}/referees/user-4", tournamentId)
                        .header("Authorization", "Bearer test-token"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("赛务管理员仅可移除现场执裁裁判"));
    }

    // ======================== 裁判测试辅助方法 ========================

    private String createTournamentWithPassword(String password) throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 1,
                                  "name": "裁判测试赛",
                                  "location": "测试馆",
                                  "tournamentType": 0,
                                  "players": [],
                                  "teams": [
                                    {"name": "A队", "members": [
                                      {"name": "A1", "jerseyNumber": 1, "captain": true},
                                      {"name": "A2", "jerseyNumber": 2, "captain": false},
                                      {"name": "A3", "jerseyNumber": 3, "captain": false},
                                      {"name": "A4", "jerseyNumber": 4, "captain": false},
                                      {"name": "A5", "jerseyNumber": 5, "captain": false},
                                      {"name": "A6", "jerseyNumber": 6, "captain": false}
                                    ]},
                                    {"name": "B队", "members": [
                                      {"name": "B1", "jerseyNumber": 1, "captain": true},
                                      {"name": "B2", "jerseyNumber": 2, "captain": false},
                                      {"name": "B3", "jerseyNumber": 3, "captain": false},
                                      {"name": "B4", "jerseyNumber": 4, "captain": false},
                                      {"name": "B5", "jerseyNumber": 5, "captain": false},
                                      {"name": "B6", "jerseyNumber": 6, "captain": false}
                                    ]}
                                  ],
                                  "refereePassword": "%s",
                                  "rule": {"bestOf": 3, "gamesToWin": 2}
                                }
                                """.formatted(password)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(response).path("data").path("tournamentId").asText();
    }

    private String createVolleyballTournament() throws Exception {
        String response = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer test-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "sportType": 1,
                                  "name": "无密码测试赛",
                                  "location": "测试馆",
                                  "tournamentType": 0,
                                  "players": [],
                                  "teams": [
                                    {"name": "A队", "members": [
                                      {"name": "A1", "jerseyNumber": 1, "captain": true},
                                      {"name": "A2", "jerseyNumber": 2, "captain": false},
                                      {"name": "A3", "jerseyNumber": 3, "captain": false},
                                      {"name": "A4", "jerseyNumber": 4, "captain": false},
                                      {"name": "A5", "jerseyNumber": 5, "captain": false},
                                      {"name": "A6", "jerseyNumber": 6, "captain": false}
                                    ]},
                                    {"name": "B队", "members": [
                                      {"name": "B1", "jerseyNumber": 1, "captain": true},
                                      {"name": "B2", "jerseyNumber": 2, "captain": false},
                                      {"name": "B3", "jerseyNumber": 3, "captain": false},
                                      {"name": "B4", "jerseyNumber": 4, "captain": false},
                                      {"name": "B5", "jerseyNumber": 5, "captain": false},
                                      {"name": "B6", "jerseyNumber": 6, "captain": false}
                                    ]}
                                  ],
                                  "rule": {"bestOf": 3, "gamesToWin": 2}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();

        return objectMapper.readTree(response).path("data").path("tournamentId").asText();
    }

    private User buildUser(String id, String openid, boolean profileCompleted) {
        User user = new User();
        user.setId(id);
        user.setOpenid(openid);
        user.setNickname(id);
        user.setAvatarUrl("https://example.com/avatar.png");
        user.setProfileCompleted(profileCompleted);
        return user;
    }
    private String insertDefaultDivision(com.scoring.backend.domain.entity.Tournament tournament) {
        com.scoring.backend.domain.entity.TournamentDivision division = new com.scoring.backend.domain.entity.TournamentDivision();
        division.setId(tournament.getId() + "D01");
        division.setTournamentId(tournament.getId());
        division.setName("默认组别");
        division.setSortOrder(0);
        division.setStatus(tournament.getStatus() == null ? 0 : tournament.getStatus());
        division.setParticipantType(0);
        division.setTournamentType(tournament.getTournamentType() == null ? 0 : tournament.getTournamentType());
        division.setGroupSize(tournament.getGroupSize());
        division.setKnockoutSlots(tournament.getKnockoutSlots());
        division.setKnockoutRounds(tournament.getKnockoutRounds());
        division.setQualifiersPerGroup(tournament.getQualifiersPerGroup());
        division.setRoundRobinRounds(tournament.getRoundRobinRounds());
        division.setCurrentStage(tournament.getCurrentStage() == null ? 1 : tournament.getCurrentStage());
        division.setKnockoutGenerated(tournament.getKnockoutGenerated() == null ? Boolean.TRUE : tournament.getKnockoutGenerated());
        division.setBestOf(tournament.getBestOf() == null ? 3 : tournament.getBestOf());
        division.setGamesToWin(tournament.getGamesToWin() == null ? 2 : tournament.getGamesToWin());
        division.setPointsToWin(tournament.getPointsToWin() == null ? 21 : tournament.getPointsToWin());
        division.setDecidingPointsToWin(tournament.getDecidingPointsToWin());
        division.setEnableDeuce(tournament.getEnableDeuce() == null ? Boolean.TRUE : tournament.getEnableDeuce());
        division.setCapPoint(tournament.getCapPoint() == null ? 30 : tournament.getCapPoint());
        division.setRoundRuleEnabled(tournament.getRoundRuleEnabled());
        division.setThirdPlaceEnabled(tournament.getThirdPlaceEnabled() == null ? Boolean.FALSE : tournament.getThirdPlaceEnabled());
        division.setThirdPlaceBestOf(tournament.getThirdPlaceBestOf());
        division.setThirdPlaceGamesToWin(tournament.getThirdPlaceGamesToWin());
        division.setThirdPlacePointsToWin(tournament.getThirdPlacePointsToWin());
        division.setThirdPlaceDecidingPointsToWin(tournament.getThirdPlaceDecidingPointsToWin());
        division.setThirdPlaceEnableDeuce(tournament.getThirdPlaceEnableDeuce());
        division.setThirdPlaceCapPoint(tournament.getThirdPlaceCapPoint());
        tournamentDivisionMapper.insert(division);
        return division.getId();
    }

}
