package com.scoring.backend.contract;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.TeamMatchItem;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.infra.file.FileService;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchLineupConfigMapper;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.MatchReportMetaMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentCustomItemMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentFavoriteMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentQualificationOverrideMapper;
import com.scoring.backend.mapper.TournamentRankingConfigMapper;
import com.scoring.backend.mapper.TournamentRefereeConfigMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.TournamentRoundRuleMapper;
import com.scoring.backend.mapper.TournamentTeamMemberMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.mapper.WebLoginSessionMapper;
import com.scoring.backend.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 兼容快照门禁：团体赛子项作废（void，双方退赛）数据形状对冻结老端 mp/v2.4.4 的只读契约。
 *
 * <p>背景：新端在实现「团体赛某子项双方退赛 = 子项作废」，数据表达固定为——
 * 子项 {@code TeamMatchItem.winnerSide="void", status=2}；子场 {@code MatchRecord}
 * {@code status=2, winnerId=null, leftGameWins=0, rightGameWins=0, gameScores=null,
 * scoreDisplay="双方退赛", retiredSide="both"}。线上 2.4.4 永不升级，其读到的
 * 字段与值必须长期稳定，故本测试把这些只读响应整体锁进 golden：
 * {@code src/test/resources/contract/mp-2.4.4/void/<名称>.json}。</p>
 *
 * <p>覆盖接口（2.4.4 渲染 void 数据时真正会读的面，两变体=「父场未结算 2:2 打平待判定」
 * 与「父场已结算（后台判定）」）：</p>
 * <ul>
 *   <li>GET /api/v1/matches/{parent}/team-lineup（两变体各一份，team-match.vue / team-record.vue 的数据源）</li>
 *   <li>GET /api/v1/matches/{voidChild}/record（void 子场战报，individual-record.vue 的数据源）</li>
 *   <li>GET /api/v1/tournaments/{id}（赛事详情，team-record.vue 取赛事名/模板/权限；
 *       注意 TournamentDetailVO 不含任何父场对阵数据——对阵在 /bracket、/groups 中，
 *       其渲染面已按 mp/v2.4.4 源码逐页分析并记入 docs/testing/小程序2.4.4契约面.md）</li>
 *   <li>GET /api/v1/matches/{parent}/record（父场战报，两变体各一份）</li>
 * </ul>
 *
 * <p>seed 方式：赛事骨架（队伍/成员/父场/组别）沿用 {@code Mp244ContractSnapshotTest} 的
 * API 创建链路（seed 1/2 固定左右位）；void 相关形状（TeamMatchItem 行、子场行、父场
 * 后台判定字段）无法经既有端点产生，全部用 Mapper 直插固定 ID、固定时间，不依赖实现中的
 * 新端点。golden 生成：{@code mvn test -Dtest=Mp244TeamMatchVoidCompatSnapshotTest
 * -Dcontract.write=true}；默认全文比对，归一化规则同 {@link ContractSnapshots#normalize}。</p>
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mp244_void_contract;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret"
})
class Mp244TeamMatchVoidCompatSnapshotTest {

    private static final String CREATOR_ID = "user-void-creator";
    private static final String AUTH = "Authorization";
    private static final String BEARER = "Bearer void-compat-token";
    private static final LocalDateTime FIXED_TIME = LocalDateTime.of(2026, 1, 1, 10, 0, 0);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TournamentMapper tournamentMapper;
    @Autowired
    private TournamentDivisionMapper tournamentDivisionMapper;
    @Autowired
    private TournamentFavoriteMapper tournamentFavoriteMapper;
    @Autowired
    private TournamentRefereeConfigMapper tournamentRefereeConfigMapper;
    @Autowired
    private TournamentRefereeGrantMapper tournamentRefereeGrantMapper;
    @Autowired
    private TournamentRankingConfigMapper tournamentRankingConfigMapper;
    @Autowired
    private TournamentQualificationOverrideMapper tournamentQualificationOverrideMapper;
    @Autowired
    private TournamentRoundRuleMapper tournamentRoundRuleMapper;
    @Autowired
    private TournamentCustomItemMapper tournamentCustomItemMapper;
    @Autowired
    private TournamentTeamMemberMapper tournamentTeamMemberMapper;
    @Autowired
    private PlayerMapper playerMapper;
    @Autowired
    private MatchRecordMapper matchRecordMapper;
    @Autowired
    private MatchEventMapper matchEventMapper;
    @Autowired
    private MatchLineupConfigMapper matchLineupConfigMapper;
    @Autowired
    private MatchReportMetaMapper matchReportMetaMapper;
    @Autowired
    private TeamMatchItemMapper teamMatchItemMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private WebLoginSessionMapper webLoginSessionMapper;
    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private AuthService authService;

    @MockBean
    private FileService fileService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(anyString())).thenReturn(CREATOR_ID);
        matchEventMapper.delete(new QueryWrapper<>());
        matchLineupConfigMapper.delete(new QueryWrapper<>());
        matchReportMetaMapper.delete(new QueryWrapper<>());
        teamMatchItemMapper.delete(new QueryWrapper<>());
        matchRecordMapper.delete(new QueryWrapper<>());
        tournamentTeamMemberMapper.delete(new QueryWrapper<>());
        tournamentQualificationOverrideMapper.delete(new QueryWrapper<>());
        tournamentRankingConfigMapper.delete(new QueryWrapper<>());
        tournamentRoundRuleMapper.delete(new QueryWrapper<>());
        tournamentCustomItemMapper.delete(new QueryWrapper<>());
        tournamentRefereeConfigMapper.delete(new QueryWrapper<>());
        tournamentRefereeGrantMapper.delete(new QueryWrapper<>());
        tournamentFavoriteMapper.delete(new QueryWrapper<>());
        playerMapper.delete(new QueryWrapper<>());
        tournamentDivisionMapper.delete(new QueryWrapper<>());
        tournamentMapper.delete(new QueryWrapper<>());
        webLoginSessionMapper.delete(new QueryWrapper<>());
        userMapper.delete(new QueryWrapper<>());

        User user = new User();
        user.setId(CREATOR_ID);
        user.setOpenid("openid-void-creator");
        user.setNickname("作废兼容创建者");
        user.setAvatarUrl("https://example.com/avatar-void.png");
        user.setProfileCompleted(true);
        userMapper.insert(user);
    }

    @Test
    void voidCompat_snapshots() throws Exception {
        // ===== 变体一：父场未结算（四项 2:2 打平 + 1 项作废，父场 status=0 待后台判定）=====
        String tournamentUnsettled = createSudirmanTournament("作废兼容杯·未结算");
        MatchRecord parentUnsettled = findParentMatch(tournamentUnsettled);
        seedVoidTeamItems(tournamentUnsettled, parentUnsettled, "m-voidu");

        // team-match.vue / team-record.vue 的数据源：void 子项卡 + 总比分 2:2 + 父场未结算
        snap(get("/api/v1/matches/{id}/team-lineup", parentUnsettled.getId()).header(AUTH, BEARER),
                "void/01-GET-matches-id-team-lineup-void-unsettled");
        // individual-record.vue 的数据源：void 子场（winnerId=null、gameScores=null、双方退赛）
        snap(get("/api/v1/matches/{id}/record", voidChildId(parentUnsettled.getId())).header(AUTH, BEARER),
                "void/02-GET-matches-id-record-void-child");
        // 赛事详情（TournamentDetailVO 不含父场对阵数据；team-record/individual-record 用它取名/模板/权限）
        snap(get("/api/v1/tournaments/{id}", tournamentUnsettled).header(AUTH, BEARER),
                "void/03-GET-tournaments-id-with-void-item");
        // 父场战报（未结算形状：scoreDisplay/winnerId/gameScores 均空）
        snap(get("/api/v1/matches/{id}/record", parentUnsettled.getId()).header(AUTH, BEARER),
                "void/04-GET-matches-id-record-parent-unsettled");

        // ===== 变体二：同一 void 数据 + 父场已结算（后台判定 2:2，左队胜）=====
        String tournamentSettled = createSudirmanTournament("作废兼容杯·已结算");
        MatchRecord parentSettled = findParentMatch(tournamentSettled);
        seedVoidTeamItems(tournamentSettled, parentSettled, "m-voids");
        MatchRecord settle = new MatchRecord();
        settle.setId(parentSettled.getId());
        settle.setStatus(2);
        settle.setWinnerId(parentSettled.getLeftPlayerId());
        settle.setScoreDisplay("2:2（后台判定）");
        matchRecordMapper.updateById(settle);

        // team-match.vue：parentMatchFinished=true → 顶部「查看战报」、void 卡仍无按钮
        snap(get("/api/v1/matches/{id}/team-lineup", parentSettled.getId()).header(AUTH, BEARER),
                "void/05-GET-matches-id-team-lineup-void-settled");
        // 父场战报（后台判定形状：status=2 + winnerId=左队 + scoreDisplay="2:2（后台判定）"）
        snap(get("/api/v1/matches/{id}/record", parentSettled.getId()).header(AUTH, BEARER),
                "void/06-GET-matches-id-record-parent-settled");
    }

    // ==================== 快照与 seed 工具 ====================

    private void snap(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                      String goldenName) throws Exception {
        ContractSnapshots.snapshot(mockMvc.perform(request), goldenName);
    }

    /** 经 API 创建苏杯五项团体赛（两队各 2 人、seed 1/2 固定左右位，跳过抽签 shuffle） */
    private String createSudirmanTournament(String name) throws Exception {
        String response = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/tournaments")
                        .header(AUTH, BEARER)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"sportType":0,"participantType":1,"teamMatchTemplate":1,"name":"%s","location":"兼容一馆",
                                 "tournamentType":0,
                                 "teams":[
                                   {"name":"兼容队甲","seed":1,"members":[{"name":"甲队长","captain":true},{"name":"甲队员","captain":false}]},
                                   {"name":"兼容队乙","seed":2,"members":[{"name":"乙队长","captain":true},{"name":"乙队员","captain":false}]}
                                 ],
                                 "rule":{"bestOf":3,"gamesToWin":2,"pointsToWin":21,"enableDeuce":true,"capPoint":30}}
                                """.formatted(name)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return objectMapper.readTree(response).path("data").path("tournamentId").asText();
    }

    /** 反查淘汰赛父场（2 队淘汰赛恰好生成 1 场 stage_type=1 父场） */
    private MatchRecord findParentMatch(String tournamentId) {
        return matchRecordMapper.selectList(new QueryWrapper<MatchRecord>()
                        .eq("tournament_id", tournamentId).eq("stage_type", 1))
                .get(0);
    }

    private String voidChildId(String parentMatchId) {
        return teamMatchItemMapper.selectList(new QueryWrapper<TeamMatchItem>()
                        .eq("match_id", parentMatchId).eq("item_code", "XD"))
                .get(0).getChildMatchId();
    }

    /**
     * 苏杯五项布阵 + 子场 seed：MS 左胜 / WS 右胜 / MD 左胜 / WD 右胜 → 2:2，
     * XD（第 5 项）作废（winnerSide="void"；子场 双方退赛 形状）。父场字段不改（变体差异由调用方处理）。
     */
    private void seedVoidTeamItems(String tournamentId, MatchRecord parent, String childIdPrefix) {
        String[] codes = {"MS", "WS", "MD", "WD", "XD"};
        String[] names = {"男单", "女单", "男双", "女双", "混双"};
        int[] playerCounts = {1, 1, 2, 2, 2};
        String[] winnerSides = {"left", "right", "left", "right", "void"};
        List<TournamentTeamMember> leftMembers = loadTeamMembers(tournamentId, parent.getLeftPlayerId());
        List<TournamentTeamMember> rightMembers = loadTeamMembers(tournamentId, parent.getRightPlayerId());

        for (int i = 0; i < codes.length; i++) {
            boolean isVoid = "void".equals(winnerSides[i]);
            boolean leftWins = "left".equals(winnerSides[i]);
            String childId = childIdPrefix + "-c" + (i + 1);

            MatchRecord child = new MatchRecord();
            child.setId(childId);
            child.setTournamentId(tournamentId);
            child.setDivisionId(parent.getDivisionId());
            child.setRoundNum(0);
            child.setMatchIndex(0);
            child.setStageType(2);
            child.setGroupNo(null);
            child.setLeftPlayerId(parent.getLeftPlayerId());
            child.setRightPlayerId(parent.getRightPlayerId());
            child.setStatus(2);
            if (isVoid) {
                // 作废形状（任务书固定）：无胜方、无比局、无比分明细，scoreDisplay + retiredSide 表达双方退赛
                child.setWinnerId(null);
                child.setScoreDisplay("双方退赛");
                child.setLeftGameWins(0);
                child.setRightGameWins(0);
                child.setGameScores(null);
                child.setRetiredSide("both");
            } else {
                child.setWinnerId(leftWins ? parent.getLeftPlayerId() : parent.getRightPlayerId());
                child.setScoreDisplay(leftWins ? "2:0" : "0:2");
                child.setLeftGameWins(leftWins ? 2 : 0);
                child.setRightGameWins(leftWins ? 0 : 2);
                child.setGameScores(leftWins
                        ? "[{\"gameNo\":1,\"leftScore\":21,\"rightScore\":12,\"winnerSide\":\"left\"},"
                          + "{\"gameNo\":2,\"leftScore\":21,\"rightScore\":15,\"winnerSide\":\"left\"}]"
                        : "[{\"gameNo\":1,\"leftScore\":12,\"rightScore\":21,\"winnerSide\":\"right\"},"
                          + "{\"gameNo\":2,\"leftScore\":15,\"rightScore\":21,\"winnerSide\":\"right\"}]");
                child.setRetiredSide(null);
            }
            matchRecordMapper.insert(child);

            TeamMatchItem item = new TeamMatchItem();
            item.setId(childIdPrefix + "-i" + (i + 1));
            item.setMatchId(parent.getId());
            item.setTournamentId(tournamentId);
            item.setDisplayOrder(i + 1);
            item.setItemCode(codes[i]);
            item.setItemName(names[i]);
            item.setPlayerCount(playerCounts[i]);
            item.setLeftMemberIdsJson(memberIdsJson(leftMembers, playerCounts[i]));
            item.setRightMemberIdsJson(memberIdsJson(rightMembers, playerCounts[i]));
            item.setChildMatchId(childId);
            item.setWinnerSide(winnerSides[i]);
            item.setStatus(2);
            item.setCreateTime(FIXED_TIME);
            item.setUpdateTime(FIXED_TIME);
            teamMatchItemMapper.insert(item);
        }
    }

    /** 与 VO 相同的成员排序口径：队长在前，display_order/id 升序 */
    private List<TournamentTeamMember> loadTeamMembers(String tournamentId, String participantId) {
        return tournamentTeamMemberMapper.selectList(new QueryWrapper<TournamentTeamMember>()
                .eq("tournament_id", tournamentId)
                .eq("participant_id", participantId)
                .orderByDesc("is_captain")
                .orderByAsc("display_order", "id"));
    }

    /** 单打取队长、双打取队长+队员（与既有布阵组合一致），序列化为 id 数组 JSON */
    private String memberIdsJson(List<TournamentTeamMember> members, int playerCount) {
        List<String> ids = members.stream().limit(playerCount).map(TournamentTeamMember::getId).toList();
        return ids.stream().map(id -> "\"" + id + "\"")
                .reduce((a, b) -> a + "," + b).map(v -> "[" + v + "]").orElse("[]");
    }
}
