package com.scoring.backend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.MatchEvent;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface MatchRecordMapper extends BaseMapper<MatchRecord> {

    @Update("UPDATE match_record SET court_no = #{court,jdbcType=INTEGER} WHERE id = #{id}")
    void updateCourt(@Param("id") String id, @Param("court") Integer court);

    @Select("""
        SELECT m.id FROM match_record m JOIN team_match_item i ON i.child_match_id = m.id
        WHERE i.match_id = #{id} ORDER BY m.id FOR UPDATE
        """)
    List<String> lockChildren(@Param("id") String id);

    record CourtEvidence(String matchId, Integer status, String payloadJson) {}

    // 仅为未结算的赛程位置批量查证，团体场次以父场 ID 汇总。
    @Select("""
        <script>
        SELECT e.match_id, 0 AS status, e.payload_json
        FROM match_event e WHERE e.event_type = 'score_snapshot' AND e.match_id IN
        <foreach item="id" collection="ids" open="(" separator="," close=")">#{id}</foreach>
        UNION ALL
        SELECT i.match_id, c.status, e.payload_json
        FROM team_match_item i JOIN match_record c ON c.id = i.child_match_id
        LEFT JOIN match_event e ON e.match_id = c.id AND e.event_type = 'score_snapshot'
        WHERE i.match_id IN
        <foreach item="id" collection="ids" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    List<CourtEvidence> courtEvidence(@Param("ids") List<String> ids);

    // 子场归属创建后不变。只锁父场，避免先锁子场或子项导致与结算、重开的锁序相反。
    @Select("""
        SELECT status FROM match_record WHERE id = (
            SELECT match_id FROM team_match_item WHERE child_match_id = #{id}
        ) FOR UPDATE
        """)
    Integer lockTeamParentStatus(@Param("id") String id);

    @Select("SELECT * FROM match_record WHERE id = #{id} FOR UPDATE")
    MatchRecord selectByIdForUpdate(@Param("id") String id);

    // 升级前已开始的排球场次，用最近局号与已提交阵容判定是否还在等填表。
    @Select("""
        SELECT CASE WHEN COALESCE(MAX(c.game_no), 0) >= g.game_no THEN 0 ELSE g.game_no END
        FROM (SELECT COALESCE(MAX(game_no), 1) AS game_no FROM match_event WHERE match_id = #{id}) g
        LEFT JOIN match_lineup_config c ON c.match_id = #{id}
        GROUP BY g.game_no
        """)
    int pendingLineupGame(@Param("id") String id);

    @Select("SELECT COUNT(*) FROM team_match_item WHERE match_id = #{id}")
    int relayLineupSize(@Param("id") String id);

    @Select("""
        SELECT game_no, payload_json FROM match_event
        WHERE match_id = #{id} AND event_type = 'score_snapshot'
        ORDER BY event_seq DESC LIMIT 1
        """)
    MatchEvent latestRelaySnapshot(@Param("id") String id);
}
