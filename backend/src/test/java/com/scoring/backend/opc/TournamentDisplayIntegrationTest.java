package com.scoring.backend.opc;

import com.scoring.backend.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:opc_display;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.flyway.enabled=false", "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql", "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=opc-display-test"
})
@AutoConfigureMockMvc
@Transactional
class TournamentDisplayIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @MockBean AuthService auth;

    @Test
    void teamLeagueCountsOnlyParentFixtureAndReadsNeverRenew() throws Exception {
        when(auth.verifyToken("owner")).thenReturn("u");
        db.update("insert into tournament(id,name,creator_user_id,participant_type) values('t','Test','u',1)");
        db.update("insert into tournament_division(id,tournament_id,name,tournament_type,participant_type) "
                + "values('d','t','League',2,1)");
        db.update("insert into match_record(id,tournament_id,division_id,round_num,stage_type,lock_token,lock_expire_time) "
                + "values('parent','t','d',1,1,'private','2030-01-01 10:00:00'),('child','t','d',1,2,null,null)");
        var before = db.queryForList("select * from match_record order by id");
        String url = "/api/v1/tournaments/t/divisions/d/display";
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        mvc.perform(get(url).header("Authorization","Bearer owner"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","private, no-store"))
                .andExpect(jsonPath("$.data.progress.total").value(1))
                .andExpect(jsonPath("$.data.pointMode").value(false))
                .andExpect(jsonPath("$.data.matches[0].lockToken").doesNotExist())
                .andExpect(jsonPath("$.data.matches[0].roundLabel").value("第 1 轮"));
        assertEquals(before,db.queryForList("select * from match_record order by id"));
    }
}
