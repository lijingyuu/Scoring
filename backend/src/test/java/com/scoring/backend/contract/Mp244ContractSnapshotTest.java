package com.scoring.backend.contract;

import cn.hutool.crypto.digest.BCrypt;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.TournamentRefereeConfig;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.domain.entity.WebLoginSession;
import com.scoring.backend.domain.vo.AuthLoginVO;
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
import com.scoring.backend.infra.file.FileService;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.mapper.WebLoginSessionMapper;
import com.scoring.backend.service.AuthService;
import org.springframework.mock.web.MockMultipartFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 小程序 2.4.4（冻结 tag mp/v2.4.4）后端契约快照门禁。
 *
 * <p>2.4.4 永不升级，其调用的 57 个后端端点（见 docs/testing/小程序2.4.4契约面.md）是不可变契约：
 * 后端只能做加法（新增可选字段/新端点），禁止改名、删除、改语义、改状态码、改错误文案。
 * 本测试对每个端点至少跑一条主流程请求，把「HTTP 状态码 + 响应体 JSON（键排序、缩进）」
 * 写入 backend/src/test/resources/contract/mp-2.4.4/&lt;序号&gt;-&lt;方法&gt;-&lt;路径&gt;.json 并全文比对。</p>
 *
 * <p>写法沿用仓库既有集成测试：{@code @SpringBootTest} + {@code @AutoConfigureMockMvc} + H2（独立库名）
 * + 禁用 Flyway + schema-h2.sql + 禁用限流 + {@code @MockBean AuthService}（verifyToken 返回固定 userId）。
 * 数据准备全部用 Mapper 直插固定 ID、固定 createTime/updateTime；服务端生成的非确定输出
 * （时间戳/雪花 id/抽签 UUID）在序列化快照前由 {@link ContractSnapshots#normalize} 归一化，
 * expected 与 actual 双侧同样应用。golden 生成：{@code mvn test -Dtest='Mp244*' -Dcontract.write=true}。</p>
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:mp244_contract;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret"
})
class Mp244ContractSnapshotTest {

    private static final String TOURNAMENT_ID = "t-mp244-1";
    private static final String DIVISION_ID = TOURNAMENT_ID + "D01";
    /** 淘汰赛决赛位（无 nextMatchId，完赛后赛事整体置 2） */
    private static final String MATCH_ID = "m-mp244-1";
    /** 未开赛场次（restart 用例） */
    private static final String RESTART_MATCH_ID = "m-mp244-2";
    private static final String CREATOR_ID = "user-creator";
    private static final String REFEREE_ID = "user-referee";
    private static final String PLAYER_LEFT_ID = "p-a";
    private static final String PLAYER_RIGHT_ID = "p-b";
    private static final String PLAYER_C_ID = "p-c";
    private static final String PLAYER_D_ID = "p-d";
    private static final String LOCK_TOKEN = "lock-tok-mp244";
    /** PC 扫码登录票据：32 位十六进制（PcLoginService TICKET_PATTERN 校验） */
    private static final String PC_TICKET = "0f1e2d3c4b5a69788796a5b4c3d2e1f0";
    /** 双级口令：后端校验 ^\\d{8,}$（不少于 8 位数字），seed 与请求体保持一致 */
    private static final String SCORER_PASSWORD = "88001122";
    private static final String ADMIN_PASSWORD = "99002233";
    private static final String NEW_SCORER_PASSWORD = "88776655";
    private static final String NEW_ADMIN_PASSWORD = "99887766";
    private static final String AUTH = "Authorization";
    private static final String BEARER = "Bearer mp244-token";
    private static final String LOCK_HEADER = "X-Match-Lock-Token";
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

        seedUsers();
        seedTournament();
    }

    // ==================== 登录态与资料 ====================

    @Test
    void auth01_loginProfileAnd401() throws Exception {
        // 01 微信登录（AuthService 出 wx 网络调用，测试内按仓库惯例 mock，门禁锁 controller 序列化形状）
        AuthLoginVO login = new AuthLoginVO();
        login.setToken("mp-244-stub-token");
        login.setProfileCompleted(false);
        when(authService.loginWithCode(anyString())).thenReturn(login);
        snap(post("/api/v1/auth/wechat-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"mp244-wx-code\"}"),
                "01-POST-auth-wechat-login");

        // 02 拉取个人资料
        snap(get("/api/v1/users/me").header(AUTH, BEARER), "02-GET-users-me");

        // 03 保存资料
        snap(post("/api/v1/auth/profile")
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"新昵称\",\"avatarUrl\":\"https://example.com/new-avatar.png\"}"),
                "03-POST-auth-profile");

        // 04 校验失败形状（昵称不能为空，小程序直接 toast message）
        snap(post("/api/v1/auth/profile")
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"   \"}"),
                "04-POST-auth-profile-400-blank-nickname");

        // 05 未登录形状（verifyToken → null，小程序据 401 静默重登）
        when(authService.verifyToken(anyString())).thenReturn(null);
        snap(get("/api/v1/users/me").header(AUTH, BEARER), "05-GET-users-me-401");
    }

    @Test
    void auth02_pcScanAndConfirm() throws Exception {
        seedPcSession("CREATED");
        // 06 上报扫码
        snap(post("/api/v1/auth/pc/scan")
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticket\":\"" + PC_TICKET + "\"}"),
                "06-POST-auth-pc-scan");

        // 07 确认授权（scan 之后 SCANNED → CONFIRMED）
        snap(post("/api/v1/auth/pc/confirm")
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticket\":\"" + PC_TICKET + "\"}"),
                "07-POST-auth-pc-confirm");
    }

    // ==================== 赛事 ====================

    @Test
    void tournament03_createAndSearch() throws Exception {
        // 08 创建赛事（纯淘汰羽毛球单打；返回雪花 id 归一化为 <id>）
        snap(post("/api/v1/tournaments")
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sportType":0,"name":"快照创建赛","location":"二馆","tournamentType":0,"knockoutSlots":4,
                                 "players":[{"name":"王小虎"},{"name":"李大海"},{"name":"赵小刚"},{"name":"钱小强"}],
                                 "rule":{"bestOf":3,"gamesToWin":2,"pointsToWin":21}}
                                """),
                "08-POST-tournaments");

        // 09 关键词搜索
        snap(get("/api/v1/tournaments?keyword=" + java.net.URLEncoder.encode("快照", java.nio.charset.StandardCharsets.UTF_8))
                .header(AUTH, BEARER), "09-GET-tournaments-keyword");
    }

    @Test
    void tournament04_detailFavoriteAndMineLists() throws Exception {
        // 10 赛事详情
        snap(get("/api/v1/tournaments/{id}", TOURNAMENT_ID).header(AUTH, BEARER), "10-GET-tournaments-id");

        // 11 收藏
        snap(post("/api/v1/tournaments/{id}/favorite", TOURNAMENT_ID).header(AUTH, BEARER),
                "11-POST-tournaments-id-favorite");

        // 12 我收藏的比赛
        snap(get("/api/v1/tournaments/mine/favorites").header(AUTH, BEARER), "12-GET-tournaments-mine-favorites");

        // 13 我创建的比赛
        snap(get("/api/v1/tournaments/mine/created").header(AUTH, BEARER), "13-GET-tournaments-mine-created");

        // 14 取消收藏
        snap(delete("/api/v1/tournaments/{id}/favorite", TOURNAMENT_ID).header(AUTH, BEARER),
                "14-DELETE-tournaments-id-favorite");
    }

    @Test
    void tournament05_divisionsBracketGroups() throws Exception {
        // 15 组别列表
        snap(get("/api/v1/tournaments/{id}/divisions", TOURNAMENT_ID).header(AUTH, BEARER),
                "15-GET-tournaments-id-divisions");

        // 16 组别详情
        snap(get("/api/v1/tournaments/{id}/divisions/{divisionId}", TOURNAMENT_ID, DIVISION_ID).header(AUTH, BEARER),
                "16-GET-tournaments-id-divisions-divisionId");

        // 17 对阵图（赛事级）
        snap(get("/api/v1/tournaments/{id}/bracket", TOURNAMENT_ID).header(AUTH, BEARER),
                "17-GET-tournaments-id-bracket");

        // 18 对阵图（组别级）
        snap(get("/api/v1/tournaments/{id}/divisions/{divisionId}/bracket", TOURNAMENT_ID, DIVISION_ID).header(AUTH, BEARER),
                "18-GET-tournaments-id-divisions-divisionId-bracket");

        // 19 小组分组成员（赛事级）
        snap(get("/api/v1/tournaments/{id}/groups", TOURNAMENT_ID).header(AUTH, BEARER),
                "19-GET-tournaments-id-groups");

        // 20 小组分组成员（组别级）
        snap(get("/api/v1/tournaments/{id}/divisions/{divisionId}/groups", TOURNAMENT_ID, DIVISION_ID).header(AUTH, BEARER),
                "20-GET-tournaments-id-divisions-divisionId-groups");
    }

    @Test
    void tournament06_standingsAndRankingConfig() throws Exception {
        // 21 小组排名（赛事级）
        snap(get("/api/v1/tournaments/{id}/group-standings", TOURNAMENT_ID).header(AUTH, BEARER),
                "21-GET-tournaments-id-group-standings");

        // 22 小组排名（组别级）
        snap(get("/api/v1/tournaments/{id}/divisions/{divisionId}/group-standings", TOURNAMENT_ID, DIVISION_ID).header(AUTH, BEARER),
                "22-GET-tournaments-id-divisions-divisionId-group-standings");

        // 23 排名规则读取（赛事级）
        snap(get("/api/v1/tournaments/{id}/ranking-config", TOURNAMENT_ID).header(AUTH, BEARER),
                "23-GET-tournaments-id-ranking-config");

        // 24 排名规则读取（组别级）
        snap(get("/api/v1/tournaments/{id}/divisions/{divisionId}/ranking-config", TOURNAMENT_ID, DIVISION_ID).header(AUTH, BEARER),
                "24-GET-tournaments-id-divisions-divisionId-ranking-config");

        // 25 更新排名规则（赛事级）
        snap(put("/api/v1/tournaments/{id}/ranking-config", TOURNAMENT_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"template\":\"BADMINTON_COMMON_1\"}"),
                "25-PUT-tournaments-id-ranking-config");

        // 26 更新排名规则（组别级）
        snap(put("/api/v1/tournaments/{id}/divisions/{divisionId}/ranking-config", TOURNAMENT_ID, DIVISION_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"template\":\"BADMINTON_COMMON_1\"}"),
                "26-PUT-tournaments-id-divisions-divisionId-ranking-config");
    }

    @Test
    void tournament07_qualificationOverridesAndKnockoutGeneration() throws Exception {
        // 27 确认出线名单（赛事级）
        snap(put("/api/v1/tournaments/{id}/qualification-overrides", TOURNAMENT_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrides\":[{\"groupNo\":1,\"rankSlot\":2,\"playerId\":\"" + PLAYER_RIGHT_ID + "\"}]}"),
                "27-PUT-tournaments-id-qualification-overrides");

        // 28 确认出线名单（组别级）
        snap(put("/api/v1/tournaments/{id}/divisions/{divisionId}/qualification-overrides", TOURNAMENT_ID, DIVISION_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrides\":[{\"groupNo\":1,\"rankSlot\":2,\"playerId\":\"" + PLAYER_RIGHT_ID + "\"}]}"),
                "28-PUT-tournaments-id-divisions-divisionId-qualification-overrides");

        // 29 淘汰赛对阵预览（赛事级）
        snap(post("/api/v1/tournaments/{id}/knockout-preview", TOURNAMENT_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON),
                "29-POST-tournaments-id-knockout-preview");

        // 30 淘汰赛对阵预览（组别级，须在生成前调用）
        snap(post("/api/v1/tournaments/{id}/divisions/{divisionId}/knockout-preview", TOURNAMENT_ID, DIVISION_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON),
                "30-POST-tournaments-id-divisions-divisionId-knockout-preview");

        // 31 生成淘汰赛（赛事级；响应无新生成 id，签名形状稳定）
        snap(post("/api/v1/tournaments/{id}/generate-knockout", TOURNAMENT_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON),
                "31-POST-tournaments-id-generate-knockout");

        // 32 生成淘汰赛（组别级）：同一组别已生成 → 409 冲突形状（小程序按 statusCode 分支提示）
        snap(post("/api/v1/tournaments/{id}/divisions/{divisionId}/generate-knockout", TOURNAMENT_ID, DIVISION_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON),
                "32-POST-tournaments-id-divisions-divisionId-generate-knockout-409");
    }

    @Test
    void tournament08_refereeAuthAndManagement() throws Exception {
        // 33 裁判口令验证（现场执裁密码 → SCORER）
        snap(post("/api/v1/tournaments/{id}/referee-auth", TOURNAMENT_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"" + SCORER_PASSWORD + "\"}"),
                "33-POST-tournaments-id-referee-auth");

        // 34 执裁名单（创建者可见全量：种子裁判 + 上一步授权的创建者）
        snap(get("/api/v1/tournaments/{id}/referees", TOURNAMENT_ID).header(AUTH, BEARER),
                "34-GET-tournaments-id-referees");

        // 35 修改执裁/编排密码
        snap(post("/api/v1/tournaments/{id}/referee-password", TOURNAMENT_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"" + NEW_SCORER_PASSWORD + "\",\"adminPassword\":\"" + NEW_ADMIN_PASSWORD + "\"}"),
                "35-POST-tournaments-id-referee-password");

        // 36 移除裁判
        snap(delete("/api/v1/tournaments/{id}/referees/{userId}", TOURNAMENT_ID, REFEREE_ID).header(AUTH, BEARER),
                "36-DELETE-tournaments-id-referees-userId");
    }

    @Test
    void tournament09_teamsListAndRename() throws Exception {
        // 37 队伍/选手列表
        snap(get("/api/v1/tournaments/{id}/teams", TOURNAMENT_ID).header(AUTH, BEARER),
                "37-GET-tournaments-id-teams");

        // 38 改选手姓名（个人赛仅允许改名）
        snap(put("/api/v1/tournaments/{id}/teams/{participantId}", TOURNAMENT_ID, PLAYER_LEFT_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"王小虎（改名）\"}"),
                "38-PUT-tournaments-id-teams-participantId");
    }

    // ==================== 比赛 ====================

    @Test
    void match10_recordAndCanOperate() throws Exception {
        // 39 比赛详情（记分恢复读取）
        snap(get("/api/v1/matches/{id}/record", MATCH_ID).header(AUTH, BEARER), "39-GET-matches-id-record");

        // 40 执裁操作权探测
        snap(get("/api/v1/matches/{id}/can-operate", MATCH_ID).header(AUTH, BEARER), "40-GET-matches-id-can-operate");
    }

    @Test
    void match11_lockHeartbeatStatusRelease() throws Exception {
        // 41 抢锁（lockExpireTime 归一化为 <ts>）
        snap(post("/api/v1/matches/{id}/lock", MATCH_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"" + LOCK_TOKEN + "\"}"),
                "41-POST-matches-id-lock");

        // 42 心跳续租
        snap(post("/api/v1/matches/{id}/heartbeat", MATCH_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"" + LOCK_TOKEN + "\"}"),
                "42-POST-matches-id-heartbeat");

        // 43 锁状态只读探测（带头 X-Match-Lock-Token）
        snap(get("/api/v1/matches/{id}/lock-status", MATCH_ID)
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN),
                "43-GET-matches-id-lock-status");

        // 44 释放锁
        snap(post("/api/v1/matches/{id}/release", MATCH_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"" + LOCK_TOKEN + "\"}"),
                "44-POST-matches-id-release");
    }

    @Test
    void match12_eventsAndLineupConfig() throws Exception {
        acquireLock();

        // 45 事件批量上报（事件补发管道）
        snap(put("/api/v1/matches/{id}/events", MATCH_ID)
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"events\":[{\"eventSeq\":1,\"eventType\":\"score_snapshot\",\"gameNo\":1,"
                                + "\"leftScore\":4,\"rightScore\":2,\"serveSide\":\"right\",\"payloadJson\":\"{\\\"side\\\":\\\"left\\\"}\"}]}"),
                "45-PUT-matches-id-events");

        // 46 保存局阵容配置（排球排阵页）
        snap(put("/api/v1/matches/{id}/lineup-config", MATCH_ID)
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"gameNo\":1,\"serveSide\":\"left\","
                                + "\"left\":{\"court\":[\"tm-left-1\",\"tm-left-2\",\"tm-left-3\",\"tm-left-4\",\"tm-left-5\",\"tm-left-6\"],\"middlePairIndexes\":[]},"
                                + "\"right\":{\"court\":[\"tm-right-1\",\"tm-right-2\",\"tm-right-3\",\"tm-right-4\",\"tm-right-5\",\"tm-right-6\"],\"middlePairIndexes\":[]}}"),
                "46-PUT-matches-id-lineup-config");

        // 47 局阵容配置读取（?gameNo= 恢复用）
        snap(get("/api/v1/matches/{id}/lineup-config", MATCH_ID)
                        .header(AUTH, BEARER)
                        .param("gameNo", "1"),
                "47-GET-matches-id-lineup-config");
    }

    @Test
    void match13_reportMetaFinishSeal() throws Exception {
        acquireLock();

        // 48 战报元信息草稿
        snap(put("/api/v1/matches/{id}/report-meta", MATCH_ID)
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"matchTypeLabel\":\"男单决赛\",\"matchTimeText\":\"2026-01-01 10:30\","
                                + "\"chiefRefereeName\":\"裁判长甲\",\"notes\":\"快照测试战报\","
                                + "\"reportLeftParticipantSignature\":\"sign-left-p\","
                                + "\"reportRightParticipantSignature\":\"sign-right-p\","
                                + "\"reportRefereeSignature\":\"sign-referee\","
                                + "\"reportMatchDateText\":\"2026-01-01\"}"),
                "48-PUT-matches-id-report-meta");

        // 49 完赛结算（决赛位完赛 → 组别与赛事整体置 2）
        snap(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\"left\",\"leftScore\":2,\"rightScore\":0,"
                                + "\"leftGameWins\":2,\"rightGameWins\":0,\"gameScores\":["
                                + "{\"gameNo\":1,\"leftScore\":21,\"rightScore\":15,\"winnerSide\":\"left\"},"
                                + "{\"gameNo\":2,\"leftScore\":21,\"rightScore\":18,\"winnerSide\":\"left\"}]}"),
                "49-PUT-matches-id-finish");

        // 50 完赛后的比赛详情（比分/事件/战报元信息/淘汰资格传播形状）
        snap(get("/api/v1/matches/{id}/record", MATCH_ID).header(AUTH, BEARER),
                "50-GET-matches-id-record-after-finish");

        // 51 战报封存
        snap(put("/api/v1/matches/{id}/report-seal", MATCH_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON),
                "51-PUT-matches-id-report-seal");
    }

    @Test
    void match14_restartAndArchiveFlow() throws Exception {
        // 52 重开比赛（未开赛场次；锁种子 + 头）
        seedLock(RESTART_MATCH_ID);
        snap(put("/api/v1/matches/{id}/restart", RESTART_MATCH_ID)
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON),
                "52-PUT-matches-id-restart");

        // 完赛（无快照）使赛事置 2，归档前置条件成立
        seedLock(MATCH_ID);
        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\"left\",\"leftScore\":2,\"rightScore\":0,"
                                + "\"leftGameWins\":2,\"rightGameWins\":0,\"gameScores\":["
                                + "{\"gameNo\":1,\"leftScore\":21,\"rightScore\":15,\"winnerSide\":\"left\"},"
                                + "{\"gameNo\":2,\"leftScore\":21,\"rightScore\":18,\"winnerSide\":\"left\"}]}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        // 53 归档
        snap(put("/api/v1/tournaments/{id}/archive", TOURNAMENT_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON),
                "53-PUT-tournaments-id-archive");

        // 54 已归档列表
        snap(get("/api/v1/tournaments/mine/archived").header(AUTH, BEARER), "54-GET-tournaments-mine-archived");

        // 55 取消归档
        snap(put("/api/v1/tournaments/{id}/unarchive", TOURNAMENT_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON),
                "55-PUT-tournaments-id-unarchive");
    }

    @Test
    void match15_validation400Shapes() throws Exception {
        // 56 完赛请求体校验失败（@NotBlank winnerSide，小程序 toast message）。
        // 注意：全局异常处理器只取 getFieldError()（多个字段同时违规时返回哪一个是非确定的），
        // 因此请求体只允许 winnerSide 单个字段违规，保证 message 形状确定。
        snap(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\" \",\"leftScore\":2,\"rightScore\":0,"
                                + "\"leftGameWins\":2,\"rightGameWins\":0,\"gameScores\":["
                                + "{\"gameNo\":1,\"leftScore\":21,\"rightScore\":15,\"winnerSide\":\"left\"}]}"),
                "56-PUT-matches-id-finish-400-blank-winnerSide");

        // 57 抢锁请求体校验失败
        snap(post("/api/v1/matches/{id}/lock", MATCH_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"),
                "57-POST-matches-id-lock-400-blank-lockToken");
    }

    @Test
    void match16_avatarUpload() throws Exception {
        // 58 头像上传（FileService 出对象存储网络调用，按仓库惯例 mock；multipart 参数名 file 与小程序
        // uni.uploadFile 一致，门禁锁 controller 序列化形状）
        when(fileService.uploadAvatar(any())).thenReturn("https://api.example.com/uploads/avatars/mp244.png");
        snap(multipart("/api/v1/files/avatars")
                        .file(new MockMultipartFile("file", "avatar.png", "image/png", new byte[]{1, 2, 3}))
                        .header(AUTH, BEARER),
                "58-POST-files-avatars");

        // 59 未登录形状（verifyToken → null；uni.uploadFile 401 与 request 相同静默重登后重传）
        when(authService.verifyToken(anyString())).thenReturn(null);
        snap(multipart("/api/v1/files/avatars")
                        .file(new MockMultipartFile("file", "avatar.png", "image/png", new byte[]{1, 2, 3}))
                        .header(AUTH, BEARER),
                "59-POST-files-avatars-401");
    }

    @Test
    void match17_teamMatchEndpoints() throws Exception {
        // ===== 团体赛 seed：经 API 创建（参赛方=队伍 + 苏杯五项模板），两队各带 seed 1/2 固定左右位 =====
        String createResponse = mockMvc.perform(post("/api/v1/tournaments")
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sportType":0,"participantType":1,"teamMatchTemplate":1,"name":"快照团体杯","location":"三馆",
                                 "tournamentType":0,
                                 "teams":[
                                   {"name":"快照队甲","seed":1,"members":[{"name":"甲队长","captain":true},{"name":"甲队员","captain":false}]},
                                   {"name":"快照队乙","seed":2,"members":[{"name":"乙队长","captain":true},{"name":"乙队员","captain":false}]}
                                 ],
                                 "rule":{"bestOf":3,"gamesToWin":2,"pointsToWin":21,"enableDeuce":true,"capPoint":30}}
                                """))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        String teamTournamentId = objectMapper.readTree(createResponse).path("data").path("tournamentId").asText();
        MatchRecord teamMatch = matchRecordMapper.selectList(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", teamTournamentId).eq("stage_type", 1)).get(0);
        List<TournamentTeamMember> leftMembers = loadTeamMembers(teamTournamentId, teamMatch.getLeftPlayerId());
        List<TournamentTeamMember> rightMembers = loadTeamMembers(teamTournamentId, teamMatch.getRightPlayerId());

        // 60 团体阵容读取（未布阵：五项模板空名单）
        snap(get("/api/v1/matches/{id}/team-lineup", teamMatch.getId()).header(AUTH, BEARER),
                "60-GET-matches-id-team-lineup");

        // 61 保存团体阵容（苏杯五项；写接口带头 X-Match-Lock-Token）
        seedLock(teamMatch.getId());
        snap(put("/api/v1/matches/{id}/team-lineup", teamMatch.getId())
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sudirmanTeamLineupBody(
                                leftMembers.get(0).getId(), leftMembers.get(1).getId(),
                                rightMembers.get(0).getId(), rightMembers.get(1).getId())),
                "61-PUT-matches-id-team-lineup");

        // 62 团体子项开赛（MS；响应含新生成子场 childMatchId，归一化为 <id>）
        seedLock(teamMatch.getId());
        var startActions = mockMvc.perform(put("/api/v1/matches/{id}/team-items/{itemCode}/start", teamMatch.getId(), "MS")
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN));
        ContractSnapshots.snapshot(startActions, "62-PUT-matches-id-team-items-itemCode-start");
        String msChildMatchId = objectMapper.readTree(startActions.andReturn().getResponse()
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .path("data").path("childMatchId").asText();
        finishTeamChildMatch(msChildMatchId, "left");
        // WS/MD 连胜推进到 3:0（开赛/完赛端点已有独立快照，这里仅作结算前置状态）
        finishTeamItemByStart(teamMatch.getId(), "WS", "left");
        finishTeamItemByStart(teamMatch.getId(), "MD", "left");

        // 63 团体赛结算（左队 3:0 达五项赛 3 胜门槛，淘汰赛允许提前结算；响应 data=null）
        seedLock(teamMatch.getId());
        snap(put("/api/v1/matches/{id}/team-match/settle", teamMatch.getId())
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN),
                "63-PUT-matches-id-team-match-settle");
    }

    // ==================== 请求/快照工具 ====================

    private void snap(MockHttpServletRequestBuilder request, String goldenName) throws Exception {
        ContractSnapshots.snapshot(mockMvc.perform(request), goldenName);
    }

    /** 真实流程抢锁（test 11 快照同一形状；这里仅做前置状态） */
    private void acquireLock() throws Exception {
        mockMvc.perform(post("/api/v1/matches/{id}/lock", MATCH_ID)
                        .header(AUTH, BEARER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"" + LOCK_TOKEN + "\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    /** 苏杯五项布阵请求体：每队 2 人（队长+队员），复用仓库既有集成测试的出场组合 */
    private String sudirmanTeamLineupBody(String leftCaptain, String leftMember, String rightCaptain, String rightMember) {
        return """
                {"items":[
                  {"itemCode":"MS","leftMemberIds":["%s"],"rightMemberIds":["%s"]},
                  {"itemCode":"WS","leftMemberIds":["%s"],"rightMemberIds":["%s"]},
                  {"itemCode":"MD","leftMemberIds":["%s","%s"],"rightMemberIds":["%s","%s"]},
                  {"itemCode":"WD","leftMemberIds":["%s","%s"],"rightMemberIds":["%s","%s"]},
                  {"itemCode":"XD","leftMemberIds":["%s","%s"],"rightMemberIds":["%s","%s"]}
                ]}
                """.formatted(
                leftCaptain, rightCaptain,
                leftMember, rightMember,
                leftCaptain, leftMember, rightCaptain, rightMember,
                leftMember, leftCaptain, rightMember, rightCaptain,
                leftCaptain, leftMember, rightCaptain, rightMember
        );
    }

    /** 团体单项 开赛→完赛（两处端点已有独立快照，这里仅作结算前置状态推进） */
    private void finishTeamItemByStart(String parentMatchId, String itemCode, String winnerSide) throws Exception {
        seedLock(parentMatchId);
        String startResponse = mockMvc.perform(put("/api/v1/matches/{id}/team-items/{itemCode}/start", parentMatchId, itemCode)
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        finishTeamChildMatch(objectMapper.readTree(startResponse).path("data").path("childMatchId").asText(), winnerSide);
    }

    /** 团体子场完赛（2:0；完赛端点已有独立快照，这里仅作前置状态） */
    private void finishTeamChildMatch(String childMatchId, String winnerSide) throws Exception {
        seedLock(childMatchId);
        boolean leftWins = "left".equals(winnerSide);
        mockMvc.perform(put("/api/v1/matches/{id}/finish", childMatchId)
                        .header(AUTH, BEARER)
                        .header(LOCK_HEADER, LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerSide\":\"" + winnerSide + "\",\"leftScore\":0,\"rightScore\":0,"
                                + "\"leftGameWins\":" + (leftWins ? 2 : 0) + ",\"rightGameWins\":" + (leftWins ? 0 : 2) + ","
                                + "\"gameScores\":["
                                + "{\"gameNo\":1,\"leftScore\":" + (leftWins ? 21 : 12) + ",\"rightScore\":" + (leftWins ? 12 : 21) + ",\"winnerSide\":\"" + winnerSide + "\"},"
                                + "{\"gameNo\":2,\"leftScore\":" + (leftWins ? 21 : 15) + ",\"rightScore\":" + (leftWins ? 15 : 21) + ",\"winnerSide\":\"" + winnerSide + "\"}]}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    /** 与 VO 相同的成员排序口径：队长在前，display_order/id 升序 */
    private List<TournamentTeamMember> loadTeamMembers(String tournamentId, String participantId) {
        return tournamentTeamMemberMapper.selectList(new QueryWrapper<TournamentTeamMember>()
                .eq("tournament_id", tournamentId)
                .eq("participant_id", participantId)
                .orderByDesc("is_captain")
                .orderByAsc("display_order", "id"));
    }

    // ==================== 种子数据（固定 ID + 固定时间） ====================

    private void seedUsers() {
        userMapper.insert(buildUser(CREATOR_ID, "openid-creator", "小明", true));
        userMapper.insert(buildUser(REFEREE_ID, "openid-referee", "小红", true));
    }

    private User buildUser(String id, String openid, String nickname, boolean profileCompleted) {
        User user = new User();
        user.setId(id);
        user.setOpenid(openid);
        user.setNickname(nickname);
        user.setAvatarUrl("https://example.com/avatar-" + id + ".png");
        user.setProfileCompleted(profileCompleted);
        return user;
    }

    private void seedTournament() {
        Tournament tournament = new Tournament();
        tournament.setId(TOURNAMENT_ID);
        tournament.setName("快照测试杯");
        tournament.setLocation("一馆");
        tournament.setStatus(1);
        tournament.setSportType(0);
        tournament.setParticipantType(0);
        tournament.setTeamMatchTemplate(0);
        tournament.setTournamentType(1);
        tournament.setKnockoutSlots(2);
        tournament.setKnockoutRounds(1);
        tournament.setQualifiersPerGroup(2);
        tournament.setRoundRobinRounds(1);
        tournament.setCurrentStage(1);
        tournament.setKnockoutGenerated(false);
        tournament.setBestOf(3);
        tournament.setGamesToWin(2);
        tournament.setPointsToWin(21);
        tournament.setEnableDeuce(true);
        tournament.setCapPoint(30);
        tournament.setCreatorUserId(CREATOR_ID);
        tournament.setFavoriteCount(0);
        tournament.setArchived(false);
        tournament.setCreateTime(FIXED_TIME);
        tournament.setUpdateTime(FIXED_TIME);
        tournamentMapper.insert(tournament);

        seedDivision(tournament);
        seedPlayers();
        seedGroupMatch();
        seedKnockoutFinalMatch();
        seedRestartMatch();
        seedRefereeGrant();
        seedRefereeConfig();
        seedTeamMembers();
    }

    private void seedDivision(Tournament tournament) {
        TournamentDivision division = new TournamentDivision();
        division.setId(DIVISION_ID);
        division.setTournamentId(TOURNAMENT_ID);
        division.setName("默认组别");
        division.setSortOrder(0);
        division.setStatus(1);
        division.setParticipantType(0);
        division.setEntryPlayerCount(1);
        division.setTournamentType(1);
        division.setKnockoutSlots(2);
        division.setKnockoutRounds(1);
        division.setQualifiersPerGroup(2);
        division.setRoundRobinRounds(1);
        division.setCurrentStage(1);
        division.setKnockoutGenerated(false);
        division.setBestOf(3);
        division.setGamesToWin(2);
        division.setPointsToWin(21);
        division.setEnableDeuce(true);
        division.setCapPoint(30);
        division.setCreateTime(FIXED_TIME);
        division.setUpdateTime(FIXED_TIME);
        tournamentDivisionMapper.insert(division);
    }

    private void seedPlayers() {
        // 4 人单循环组：A 胜 B/C，B 胜 D，C 胜 D → A 全胜独占第 1；B/C 战绩完全相同
        //（各 1 胜 1 负、局分/点分差一致且互不交手）→ 第 2 名出线槽位存在真实未裁定并列，
        // 供 qualification-overrides（人工裁定并列槽位）构造 200 主流程
        playerMapper.insert(buildPlayer(PLAYER_LEFT_ID, "王小虎", 1, 1, 1));
        playerMapper.insert(buildPlayer(PLAYER_RIGHT_ID, "李大海", 2, 1, 2));
        playerMapper.insert(buildPlayer(PLAYER_C_ID, "赵小刚", 3, 1, 3));
        playerMapper.insert(buildPlayer(PLAYER_D_ID, "钱小强", 4, 1, 4));
    }

    private Player buildPlayer(String id, String name, int seedRank, int groupNo, int groupPosition) {
        Player player = new Player();
        player.setId(id);
        player.setTournamentId(TOURNAMENT_ID);
        player.setDivisionId(DIVISION_ID);
        player.setName(name);
        player.setSeedRank(seedRank);
        player.setGroupNo(groupNo);
        player.setGroupPosition(groupPosition);
        player.setCreateTime(FIXED_TIME);
        return player;
    }

    /** 小组赛已完赛 4 场（B/C 并列槽位未裁定）：小组排名/出线裁定/淘汰赛预览的前置状态 */
    private void seedGroupMatch() {
        seedFinishedGroupMatch("m-mp244-g1", PLAYER_LEFT_ID, PLAYER_RIGHT_ID, 21, 8);
        seedFinishedGroupMatch("m-mp244-g2", PLAYER_LEFT_ID, PLAYER_C_ID, 21, 8);
        seedFinishedGroupMatch("m-mp244-g3", PLAYER_RIGHT_ID, PLAYER_D_ID, 21, 15);
        seedFinishedGroupMatch("m-mp244-g4", PLAYER_C_ID, PLAYER_D_ID, 21, 15);
    }

    private void seedFinishedGroupMatch(String matchId, String leftId, String rightId, int ls, int rs) {
        MatchRecord match = new MatchRecord();
        match.setId(matchId);
        match.setTournamentId(TOURNAMENT_ID);
        match.setDivisionId(DIVISION_ID);
        match.setRoundNum(1);
        match.setMatchIndex(1);
        match.setStageType(0);
        match.setGroupNo(1);
        match.setLeftPlayerId(leftId);
        match.setRightPlayerId(rightId);
        match.setStatus(2);
        match.setWinnerId(leftId);
        match.setScoreDisplay("2:0");
        match.setLeftGameWins(2);
        match.setRightGameWins(0);
        match.setGameScores("[{\"gameNo\":1,\"leftScore\":" + ls + ",\"rightScore\":" + rs + ",\"winnerSide\":\"left\"},"
                + "{\"gameNo\":2,\"leftScore\":" + ls + ",\"rightScore\":" + rs + ",\"winnerSide\":\"left\"}]");
        matchRecordMapper.insert(match);
    }

    /** 淘汰赛决赛位（无 nextMatchId）：锁/记分/完赛/战报用例的主场次 */
    private void seedKnockoutFinalMatch() {
        MatchRecord match = new MatchRecord();
        match.setId(MATCH_ID);
        match.setTournamentId(TOURNAMENT_ID);
        match.setDivisionId(DIVISION_ID);
        match.setRoundNum(1);
        match.setMatchIndex(1);
        match.setStageType(1);
        match.setLeftPlayerId(PLAYER_LEFT_ID);
        match.setRightPlayerId(PLAYER_RIGHT_ID);
        match.setStatus(1);
        matchRecordMapper.insert(match);
    }

    /** 未开赛场次：restart 用例（双方未定、无下游） */
    private void seedRestartMatch() {
        MatchRecord match = new MatchRecord();
        match.setId(RESTART_MATCH_ID);
        match.setTournamentId(TOURNAMENT_ID);
        match.setDivisionId(DIVISION_ID);
        match.setRoundNum(1);
        match.setMatchIndex(2);
        match.setStageType(1);
        match.setStatus(0);
        matchRecordMapper.insert(match);
    }

    private void seedRefereeGrant() {
        TournamentRefereeGrant grant = new TournamentRefereeGrant();
        grant.setId("grant-referee-1");
        grant.setTournamentId(TOURNAMENT_ID);
        grant.setUserId(REFEREE_ID);
        grant.setGrantRole("SCORER");
        grant.setCreateTime(FIXED_TIME);
        tournamentRefereeGrantMapper.insert(grant);
    }

    /** 双口令（现场执裁/编排）BCrypt 固定哈希：供 referee-auth 验证 */
    private void seedRefereeConfig() {
        TournamentRefereeConfig config = new TournamentRefereeConfig();
        config.setId("refcfg-mp244-1");
        config.setTournamentId(TOURNAMENT_ID);
        config.setPasswordHash(BCrypt.hashpw(SCORER_PASSWORD, BCrypt.gensalt()));
        config.setAdminPasswordHash(BCrypt.hashpw(ADMIN_PASSWORD, BCrypt.gensalt()));
        config.setCreateTime(FIXED_TIME);
        config.setUpdateTime(FIXED_TIME);
        tournamentRefereeConfigMapper.insert(config);
    }

    /** 阵容配置（lineup-config）校验要求场上恰好 6 名队员且属于参赛方成员名单 */
    private void seedTeamMembers() {
        for (int i = 1; i <= 6; i++) {
            tournamentTeamMemberMapper.insert(buildTeamMember("tm-left-" + i, PLAYER_LEFT_ID, "虎队员" + i, i));
            tournamentTeamMemberMapper.insert(buildTeamMember("tm-right-" + i, PLAYER_RIGHT_ID, "海队员" + i, i));
        }
    }

    private TournamentTeamMember buildTeamMember(String id, String participantId, String name, int displayOrder) {
        TournamentTeamMember member = new TournamentTeamMember();
        member.setId(id);
        member.setTournamentId(TOURNAMENT_ID);
        member.setParticipantId(participantId);
        member.setName(name);
        member.setDisplayOrder(displayOrder);
        member.setCreateTime(FIXED_TIME);
        return member;
    }

    /** PC 扫码登录会话票据（CREATED，未过期） */
    private void seedPcSession(String status) {
        WebLoginSession session = new WebLoginSession();
        session.setTicket(PC_TICKET);
        session.setStatus(status);
        session.setExpireTime(LocalDateTime.now().plusMinutes(5));
        session.setCreateTime(FIXED_TIME);
        session.setUpdateTime(FIXED_TIME);
        webLoginSessionMapper.insert(session);
    }

    /** 直接置库锁字段（等价 controller 包 MatchLockTestSupport.withMatchLock 的种子方式） */
    private void seedLock(String matchId) {
        MatchRecord update = new MatchRecord();
        update.setId(matchId);
        update.setLockedByUserId(CREATOR_ID);
        update.setLockToken(LOCK_TOKEN);
        update.setLockExpireTime(LocalDateTime.now().plusMinutes(5));
        matchRecordMapper.updateById(update);
    }
}
