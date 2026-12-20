package com.scoring.backend.opc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:opc_workbench;MODE=MySQL;DATABASE_TO_LOWER=TRUE;QUERY_STATISTICS=TRUE;QUERY_STATISTICS_MAX_ENTRIES=2000",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.flyway.enabled=false", "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql", "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=workbench-test-only"
})
@AutoConfigureMockMvc
class TournamentWorkbenchIntegrationTest {
    static final String PATH = "/api/v1/tournaments/mine/workbench";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @MockBean AuthService auth;

    @BeforeEach
    void setup() {
        when(auth.verifyToken(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        for (String table : new String[]{"match_event", "match_record", "tournament_referee_grant",
                "tournament_favorite", "tournament_division", "tournament"}) {
            db.update("DELETE FROM " + table);
        }
        tournament("t");
        division("t", "d", 0);
        match("t", "d", "m", 1, 0);
    }

    private void tournament(String id) {
        db.update("INSERT INTO tournament(id,name,status,creator_user_id) VALUES(?,?,1,'owner')", id, id);
    }

    private void division(String t, String id, int type) {
        db.update("INSERT INTO tournament_division(id,tournament_id,name,status,tournament_type,knockout_generated) VALUES(?,?,?,1,?,?)",
                id, t, id, type, type == 0);
    }

    private void match(String t, String d, String id, int stage, int status) {
        db.update("""
                INSERT INTO match_record(id,tournament_id,division_id,stage_type,status,round_num,left_player_id,right_player_id)
                VALUES(?,?,?,?,?,1,'a','b')
                """, id, t, d, stage, status);
    }

    private void event(String match, int seq, String type, String reason, boolean ended) {
        db.update("""
                INSERT INTO match_event(id,match_id,event_seq,event_type,game_no,left_score,right_score,serve_side,payload_json)
                VALUES(?,?,?,?,1,0,0,'left',?)
                """, match + seq, match, seq, type, "{\"reason\" : \"" + reason + "\",\"runtime\":{\"matchEnded\":" + ended + "}}");
    }

    private JsonNode items(String user) throws Exception {
        byte[] raw = mvc.perform(get(PATH).header("Authorization", "Bearer " + user)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        JsonNode items = json.readTree(raw).required("data").required("items");
        assertFalse(items.toString().matches(".*(lockToken|private-token|payloadJson|lockedByUserId|refereeName).*"));
        return items;
    }

    private JsonNode first() throws Exception {
        return items("owner").required(0);
    }

    @Test
    void onlyCreatorAndAdminIncludingRevocationAndArchive() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        db.update("INSERT INTO tournament_referee_grant(id,tournament_id,user_id,grant_role) VALUES " +
                "('1','t','admin','ADMIN'),('2','t','owner','ADMIN'),('3','t','judge','SCORER')");
        db.update("INSERT INTO tournament_favorite(id,user_id,tournament_id) VALUES ('f','fan','t'),('o','owner','t')");
        assertEquals(1, items("owner").size());
        assertTrue(first().required("favorite").asBoolean());
        assertEquals("CREATOR", first().required("role").asText());
        assertEquals("ADMIN", items("admin").get(0).required("role").asText());
        assertTrue(items("judge").isEmpty());
        assertTrue(items("fan").isEmpty());
        db.update("UPDATE tournament_referee_grant SET grant_role='SCORER' WHERE user_id='admin'");
        assertTrue(items("admin").isEmpty());
        db.update("UPDATE tournament_referee_grant SET grant_role='ADMIN' WHERE user_id='admin'");
        db.update("UPDATE tournament SET archived=true");
        assertTrue(items("admin").isEmpty());
        assertTrue(items("owner").isEmpty());
    }

    @Test
    void scoringEvidenceAndLockTransitions() throws Exception {
        assertEquals("OVERVIEW", first().get("recommendedTarget").asText());
        db.update("UPDATE match_record SET locked_by_user_id='judge',lock_token='private-token',lock_expire_time=DATEADD('DAY',1,CURRENT_TIMESTAMP)");
        event("m", 1, "score_snapshot", "init", false);
        event("m", 2, "side_switch", "manual", false);
        event("m", 3, "lineup_snapshot", "court_setup", false);
        assertEquals("CLAIMED", first().get("state").asText());
        assertEquals("OVERVIEW", first().get("recommendedTarget").asText());
        event("m", 4, "score_snapshot", "score", false);
        assertEquals("SCORING", first().get("state").asText());
        event("m", 5, "score_snapshot", "undo", false);
        assertEquals("LIVE", first().get("recommendedTarget").asText());
        db.update("UPDATE match_record SET lock_expire_time=CURRENT_TIMESTAMP");
        assertEquals("VERIFY", first().get("state").asText());
        event("m", 6, "score_snapshot", "retire", true);
        assertEquals("SETTLE", first().get("state").asText());
        assertEquals(0, first().at("/divisions/0/finishedMatchCount").intValue());
        db.update("DELETE FROM match_event");
        assertEquals("READY", first().get("state").asText());
        event("m", 1, "score_snapshot", "retire", true);
        assertEquals("SETTLE", first().get("state").asText());
    }

    @Test
    void multiDivisionPromotionFinalAndThirdPlace() throws Exception {
        db.update("UPDATE tournament_division SET tournament_type=1, knockout_generated=false");
        db.update("UPDATE match_record SET stage_type=0,status=2");
        division("t", "second", 2);
        match("t", "second", "rr", 1, 0);
        assertEquals("PROMOTE", first().get("state").asText());
        assertEquals("d", first().get("recommendedDivisionId").asText());
        event("rr", 1, "score_snapshot", "score", false);
        assertEquals("second", first().get("recommendedDivisionId").asText());
        db.update("UPDATE tournament_division SET knockout_generated=true,third_place_enabled=true WHERE id='d'");
        match("t", "d", "final", 1, 2);
        match("t", "d", "bronze", 1, 0);
        db.update("UPDATE match_record SET match_role=1 WHERE id='bronze'");
        event("bronze", 1, "score_snapshot", "score", false);
        assertEquals("CHOOSE", first().get("recommendedTarget").asText());
        db.update("UPDATE match_record SET status=2 WHERE id='rr'");
        db.update("UPDATE tournament_division SET status=2");
        assertEquals("VERIFY", first().get("state").asText());
        db.update("UPDATE match_record SET status=2");
        assertEquals("FINISHED", first().get("state").asText());
        assertEquals("BRACKET", first().at("/divisions/0/recommendedTarget").asText());
        assertEquals("ROUND_ROBIN", first().at("/divisions/1/phase").asText());
        assertEquals("RANKINGS", first().at("/divisions/1/recommendedTarget").asText());
    }

    @Test
    void byesUnknownOpponentsAndNonPointMode() throws Exception {
        match("t", "d", "bye", 1, 2);
        match("t", "d", "future", 1, 0);
        match("t", "d", "child", 2, 2);
        db.update("UPDATE match_record SET right_player_id=null WHERE id IN ('bye','future')");
        event("future", 1, "score_snapshot", "score", false);
        assertEquals(2, first().at("/divisions/0/generatedMatchCount").intValue());
        assertEquals("READY", first().get("state").asText());
        event("m", 1, "score_snapshot", "score", false);
        db.update("UPDATE tournament_division SET entry_player_count=2");
        assertEquals("UNKNOWN", first().get("state").asText());
        assertTrue(first().at("/divisions/0/verificationCount").isNull());
        db.update("UPDATE tournament SET sport_type=1,participant_type=1");
        db.update("UPDATE match_record SET status=2 WHERE id='m'");
        assertEquals("STARTED", first().get("state").asText());
        db.update("UPDATE match_record SET status=2,right_player_id='b' WHERE id='future'");
        db.update("UPDATE tournament_division SET status=2");
        assertEquals("BRACKET", first().get("recommendedTarget").asText());
    }

    @Test
    void nestedOrUnreadableHistoryDoesNotInventAnIncident() throws Exception {
        event("m", 1, "score_snapshot", "init", false);
        event("m", 2, "score_snapshot", "undo", false);
        db.update("UPDATE match_event SET payload_json=? WHERE event_seq=1",
                "{\"reason\":\"init\",\"runtime\":{\"reason\":\"score\"}}");
        assertEquals("UNKNOWN", first().get("state").asText());
        db.update("UPDATE match_event SET payload_json='broken' WHERE event_seq=2");
        assertEquals("OVERVIEW", first().get("recommendedTarget").asText());
        assertTrue(first().at("/divisions/0/verificationCount").isNull());
    }

    // ── R6-06 专项回归：多组别并列推荐（C20-C28） ──────────────────────

    private void finishMatch(String id) {
        db.update("UPDATE match_record SET status=2 WHERE id=?", id);
    }

    private void finishDivision(String id) {
        db.update("UPDATE tournament_division SET status=2 WHERE id=?", id);
    }

    private void claimMatch(String id) {
        db.update("UPDATE match_record SET locked_by_user_id='judge',lock_token='private-token',lock_expire_time=DATEADD('DAY',1,CURRENT_TIMESTAMP) WHERE id=?", id);
        event(id, 1, "score_snapshot", "init", false);
    }

    private void scoreMatch(String id) {
        claimMatch(id);
        event(id, 2, "score_snapshot", "score", false);
    }

    private JsonNode division(JsonNode item, String id) {
        for (JsonNode d : item.withArray("divisions"))
            if (id.equals(d.path("divisionId").asText())) return d;
        throw new AssertionError("missing division " + id);
    }

    /** C20/C21：甲组 FINISHED，乙/丙并列 READY 或 CLAIMED 时必须 CHOOSE，不得放行 OVERVIEW。 */
    @Test
    void tiedOverviewAndClaimedTargetsStillChoose() throws Exception {
        finishMatch("m");
        finishDivision("d");
        division("t", "yi", 0);
        match("t", "yi", "myi", 1, 0);
        division("t", "bing", 0);
        match("t", "bing", "mbing", 1, 0);
        JsonNode first = first();
        assertEquals("READY", first.get("state").asText());
        assertEquals("CHOOSE", first.get("recommendedTarget").asText());
        assertTrue(first.get("recommendedDivisionId").isNull());
        assertEquals("BRACKET", division(first, "d").get("recommendedTarget").asText());
        claimMatch("myi");
        claimMatch("mbing");
        first = first();
        assertEquals("CLAIMED", first.get("state").asText());
        assertEquals("CHOOSE", first.get("recommendedTarget").asText());
        assertTrue(first.get("recommendedDivisionId").isNull());
        assertEquals(1, division(first, "yi").get("claimedCount").intValue());
        assertEquals(0, division(first, "yi").get("scoringCount").intValue());
        assertEquals("OVERVIEW", division(first, "yi").get("recommendedTarget").asText());
    }

    /** C22/C23：唯一最高优先级组别保持直接进入，不弹选择窗口。 */
    @Test
    void singleTopPriorityDivisionsStillGoDirectly() throws Exception {
        finishMatch("m");
        finishDivision("d");
        division("t", "yi", 0);
        match("t", "yi", "myi", 1, 0);
        JsonNode first = first();
        assertEquals("READY", first.get("state").asText());
        assertEquals("OVERVIEW", first.get("recommendedTarget").asText());
        assertEquals("yi", first.get("recommendedDivisionId").asText());
        scoreMatch("myi");
        first = first();
        assertEquals("SCORING", first.get("state").asText());
        assertEquals("LIVE", first.get("recommendedTarget").asText());
        assertEquals("yi", first.get("recommendedDivisionId").asText());
    }

    /** C25：VERIFY 优先于 SCORING、READY，不弹选择窗口。 */
    @Test
    void verifyBeatsScoringAndReady() throws Exception {
        finishMatch("m");
        finishDivision("d");
        division("t", "yi", 0);
        match("t", "yi", "myi", 1, 0);
        scoreMatch("myi");
        division("t", "bing", 0);
        match("t", "bing", "mbing", 1, 0);
        scoreMatch("mbing");
        db.update("UPDATE match_record SET lock_expire_time=CURRENT_TIMESTAMP WHERE id='mbing'");
        JsonNode first = first();
        assertEquals("VERIFY", first.get("state").asText());
        assertEquals("LIVE", first.get("recommendedTarget").asText());
        assertEquals("bing", first.get("recommendedDivisionId").asText());
    }

    /** C26：PROMOTE 优先于 READY 与 FINISHED，且整项赛事不标记完赛。 */
    @Test
    void promoteBeatsReadyAndFinished() throws Exception {
        finishMatch("m");
        finishDivision("d");
        division("t", "zu", 1);
        match("t", "zu", "mzu", 0, 2);
        division("t", "bing", 0);
        match("t", "bing", "mbing", 1, 0);
        JsonNode first = first();
        assertEquals("PROMOTE", first.get("state").asText());
        assertEquals("LIVE", first.get("recommendedTarget").asText());
        assertEquals("zu", first.get("recommendedDivisionId").asText());
        assertTrue(division(first, "d").get("recommendedTarget").asText().equals("BRACKET"));
    }

    /** C24 及边界：并列 SCORING、VERIFY、SETTLE 一律 CHOOSE。 */
    @Test
    void tiedScoringVerifyAndSettleTargetsStillChoose() throws Exception {
        division("t", "yi", 0);
        match("t", "yi", "myi", 1, 0);
        division("t", "bing", 0);
        match("t", "bing", "mbing", 1, 0);
        scoreMatch("myi");
        scoreMatch("mbing");
        JsonNode first = first();
        assertEquals("SCORING", first.get("state").asText());
        assertEquals("CHOOSE", first.get("recommendedTarget").asText());
        assertTrue(first.get("recommendedDivisionId").isNull());
        db.update("UPDATE match_record SET lock_expire_time=CURRENT_TIMESTAMP");
        first = first();
        assertEquals("VERIFY", first.get("state").asText());
        assertEquals("CHOOSE", first.get("recommendedTarget").asText());
    }

    /** C27：全部 FINISHED（淘汰赛/循环赛/小组加淘汰赛）保持 CHOOSE。 */
    @Test
    void allFinishedDivisionsStillChoose() throws Exception {
        finishMatch("m");
        finishDivision("d");
        division("t", "rr", 2);
        match("t", "rr", "mrr", 1, 0);
        finishMatch("mrr");
        finishDivision("rr");
        db.update("INSERT INTO tournament_division(id,tournament_id,name,status,tournament_type,knockout_generated) VALUES('zk','t','zk',1,1,true)");
        db.update("INSERT INTO match_record(id,tournament_id,division_id,stage_type,status,round_num,left_player_id,right_player_id) VALUES('mzg','t','zk',0,2,1,'a','b'),('mzk','t','zk',1,2,1,'a','b')");
        finishDivision("zk");
        JsonNode first = first();
        assertEquals("FINISHED", first.get("state").asText());
        assertEquals("CHOOSE", first.get("recommendedTarget").asText());
        assertTrue(first.get("recommendedDivisionId").isNull());
        assertEquals("BRACKET", division(first, "d").get("recommendedTarget").asText());
        assertEquals("RANKINGS", division(first, "rr").get("recommendedTarget").asText());
        assertEquals("BRACKET", division(first, "zk").get("recommendedTarget").asText());
    }

    /** C28：全部 READY 保持 CHOOSE，组别原始稳定顺序不重排。 */
    @Test
    void allReadyDivisionsStillChooseWithStableOrder() throws Exception {
        division("t", "yi", 0);
        match("t", "yi", "myi", 1, 0);
        division("t", "bing", 0);
        match("t", "bing", "mbing", 1, 0);
        JsonNode first = first();
        assertEquals("READY", first.get("state").asText());
        assertEquals("CHOOSE", first.get("recommendedTarget").asText());
        assertTrue(first.get("recommendedDivisionId").isNull());
        List<String> ids = new ArrayList<>();
        for (JsonNode d : first.withArray("divisions")) ids.add(d.get("divisionId").asText());
        assertArrayEquals(new String[]{"bing", "d", "yi"}, ids.toArray());
    }

    private int queries() {
        return db.queryForObject("""
                SELECT COALESCE(SUM(execution_count),0) FROM information_schema.query_statistics
                WHERE UPPER(TRIM(sql_statement)) LIKE 'SELECT %'
                  AND LOWER(sql_statement) NOT LIKE '%query_statistics%'
                """, Integer.class);
    }

    @Test
    void queryCountDoesNotScalePerTournament() throws Exception {
        event("m", 1, "score_snapshot", "score", false);
        event("m", 2, "score_snapshot", "undo", false);
        int before = queries();
        assertEquals(1, items("owner").size());
        int single = queries() - before;
        for (int i = 1; i <= 20; i++) {
            tournament("t" + i);
            division("t" + i, "d" + i, 0);
            match("t" + i, "d" + i, "m" + i, 1, 0);
            event("m" + i, 1, "score_snapshot", "score", false);
            event("m" + i, 2, "score_snapshot", "undo", false);
        }
        before = queries();
        assertEquals(21, items("owner").size());
        assertEquals(5, single);
        assertEquals(single, queries() - before);
    }
}
