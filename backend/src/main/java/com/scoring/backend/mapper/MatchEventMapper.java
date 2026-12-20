package com.scoring.backend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.scoring.backend.domain.entity.MatchEvent;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface MatchEventMapper extends BaseMapper<MatchEvent> {
    /** 只取每场最后一条，用 (match_id, event_seq) 唯一索引定位。调用方排除空集合。 */
    @Select("""
            <script>
            SELECT e.* FROM match_event e
            JOIN (
                SELECT match_id, MAX(event_seq) AS seq FROM match_event
                WHERE match_id IN
                <foreach item="id" collection="ids" open="(" separator="," close=")">#{id}</foreach>
                GROUP BY match_id
            ) latest ON e.match_id = latest.match_id AND e.event_seq = latest.seq
            </script>
            """)
    List<MatchEvent> selectLatestByMatchIds(@Param("ids") List<String> ids);
}
