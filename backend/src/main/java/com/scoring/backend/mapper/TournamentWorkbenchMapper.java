package com.scoring.backend.mapper;

import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.Tournament;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

public interface TournamentWorkbenchMapper {
    @Select("""
        SELECT t.id, t.name, t.location, t.creator_user_id, t.status, t.sport_type,
               t.participant_type, t.team_match_template, t.tournament_type, t.create_time,
               t.favorite_count, (f.id IS NOT NULL) AS favorite
        FROM tournament t
        LEFT JOIN tournament_favorite f ON f.tournament_id = t.id AND f.user_id = #{user}
        WHERE t.archived = FALSE AND (t.creator_user_id = #{user} OR EXISTS (
            SELECT 1 FROM tournament_referee_grant g
            WHERE g.tournament_id = t.id AND g.user_id = #{user} AND g.grant_role = 'ADMIN'
        ))
        ORDER BY t.create_time DESC, t.id
        """)
    List<Tournament> managed(@Param("user") String user);

    // 最新事件是撤销、换边等时，只需知道是否曾得分，绝不把历史快照列表带出数据库。
    @Select("""
        <script>
        SELECT DISTINCT match_id FROM match_event
        WHERE event_type = 'score_snapshot' AND match_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        AND CASE WHEN JSON_VALID(payload_json)
            THEN JSON_UNQUOTE(JSON_EXTRACT(payload_json, '$.reason')) = 'score'
            ELSE FALSE END
        </script>
        """)
    List<String> withScore(@Param("ids") List<String> ids);

    // H2 没有 MySQL JSON_EXTRACT。每场最多取一个候选，再由 Jackson 核实顶层 reason。
    @Select("""
        <script>
        SELECT e.match_id, e.payload_json FROM match_event e JOIN (
            SELECT match_id, MIN(event_seq) AS seq FROM match_event
            WHERE event_type = 'score_snapshot' AND match_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            AND payload_json IS JSON OBJECT
            AND REGEXP_LIKE(payload_json, '"reason"\\s*:\\s*"score"')
            GROUP BY match_id
        ) candidate ON e.match_id = candidate.match_id AND e.event_seq = candidate.seq
        </script>
        """)
    List<MatchEvent> scoreCandidatesH2(@Param("ids") List<String> ids);
}
