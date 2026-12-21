package com.scoring.backend.service.match;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.scoring.backend.common.ConflictException;
import com.scoring.backend.domain.dto.FinishMatchReq;
import com.scoring.backend.domain.dto.FinishMatchReq.GameScore;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.TeamMatchItem;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class RelaySettlementValidation {
    private static final String INVALID_SCORE = "接力比分不一致，请核对分段";
    private static final String UNSYNCED_SCORE = "比分未同步，请联网后重试";
    private static final String CONFLICTING_SEGMENTS = "分段记录不一致，请核对比分";

    private RelaySettlementValidation() {
    }

    static GameScore validate(FinishMatchReq req, MatchRecord match, int segmentCount, int baseScore,
                              TeamMatchItemMapper lineupMapper, MatchEventMapper eventMapper) {
        List<GameScore> segments = req.getRelaySegmentScores();
        if (req.getRetiredSide() != null && !req.getRetiredSide().isBlank()
                || segments == null || segments.size() != segmentCount
                || req.getGameScores() == null || req.getGameScores().size() != 1
                || match.getLeftPlayerId() == null || match.getLeftPlayerId().isBlank()
                || match.getRightPlayerId() == null || match.getRightPlayerId().isBlank()
                || match.getLeftPlayerId().equals(match.getRightPlayerId())) {
            throw new IllegalArgumentException(INVALID_SCORE);
        }
        int left = 0;
        int right = 0;
        for (int i = 0; i < segments.size(); i++) {
            GameScore score = segments.get(i);
            int segment = i + 1;
            if (score == null || !Objects.equals(score.getGameNo(), segment)
                    || score.getLeftScore() == null || score.getRightScore() == null
                    || score.getLeftScore() < left || score.getRightScore() < right
                    || score.getLeftScore().equals(score.getRightScore())
                    || Math.max(score.getLeftScore(), score.getRightScore()) != baseScore * segment
                    || !winner(score.getLeftScore(), score.getRightScore()).equals(score.getWinnerSide())) {
                throw new IllegalArgumentException(INVALID_SCORE);
            }
            left = score.getLeftScore();
            right = score.getRightScore();
        }
        GameScore result = segments.get(segmentCount - 1);
        GameScore game = req.getGameScores().get(0);
        boolean leftWon = "left".equals(result.getWinnerSide());
        if (!sameScore(result, req.getLeftScore(), req.getRightScore())
                || game == null || !Objects.equals(game.getGameNo(), 1)
                || !sameScore(result, game.getLeftScore(), game.getRightScore())
                || !result.getWinnerSide().equals(game.getWinnerSide())
                || !result.getWinnerSide().equals(req.getWinnerSide())
                || !Objects.equals(req.getLeftGameWins(), leftWon ? 1 : 0)
                || !Objects.equals(req.getRightGameWins(), leftWon ? 0 : 1)) {
            throw new IllegalArgumentException(INVALID_SCORE);
        }

        String matchId = match.getId();
        validateLineup(lineupMapper.selectListByMatchIdForUpdate(matchId), segmentCount);
        List<Integer> sequences = eventMapper.selectSequencesForUpdate(matchId);
        if (sequences.isEmpty()) {
            throw new ConflictException(UNSYNCED_SCORE);
        }
        for (int i = 0; i < sequences.size(); i++) {
            if (sequences.get(i) != i + 1) {
                throw new ConflictException(UNSYNCED_SCORE);
            }
        }

        MatchEvent latest = eventMapper.selectOne(new QueryWrapper<MatchEvent>()
                .eq("match_id", matchId).eq("event_seq", sequences.get(sequences.size() - 1)).last("FOR UPDATE"));
        if (!Objects.equals(latest.getGameNo(), segmentCount)
                || !sameScore(result, latest.getLeftScore(), latest.getRightScore())) {
            throw new ConflictException(UNSYNCED_SCORE);
        }
        JSONObject payload = parsePayload(latest);
        if (!(payload.get("runtime") instanceof Map<?, ?> runtime)
                || !numberEquals(runtime.get("leftScore"), left)
                || !numberEquals(runtime.get("rightScore"), right)
                || !numberEquals(runtime.get("currentSegmentNo"), segmentCount)
                || runtime.containsKey("currentGameNo") && !numberEquals(runtime.get("currentGameNo"), segmentCount)
                || Boolean.FALSE.equals(runtime.get("matchEnded"))
                || Boolean.TRUE.equals(runtime.get("segmentSwitchPending"))) {
            throw new ConflictException(UNSYNCED_SCORE);
        }
        Object snapshotSegments = runtime.get("segmentScores");
        if (snapshotSegments == null) {
            List<MatchEvent> history = eventMapper.selectList(new QueryWrapper<MatchEvent>()
                    .eq("match_id", matchId).orderByAsc("event_seq").last("FOR UPDATE"));
            validateHistoricalScores(history, segments, baseScore);
        } else {
            if (!Boolean.TRUE.equals(runtime.get("matchEnded"))
                    || !Boolean.FALSE.equals(runtime.get("segmentSwitchPending"))) {
                throw new ConflictException(UNSYNCED_SCORE);
            }
            validateSnapshotSegments(snapshotSegments, segments);
        }
        return result;
    }

    private static void validateLineup(List<TeamMatchItem> lineup, int segmentCount) {
        if (lineup.size() != segmentCount) {
            throw new IllegalArgumentException("接力阵容不完整，请核对分段");
        }
        boolean[] present = new boolean[segmentCount];
        for (TeamMatchItem item : lineup) {
            Integer segment = item.getDisplayOrder();
            if (segment == null || segment < 1 || segment > segmentCount || present[segment - 1]
                    || !("R" + segment).equals(item.getItemCode())
                    || !validPair(item.getLeftMemberIdsJson()) || !validPair(item.getRightMemberIdsJson())) {
                throw new IllegalArgumentException("接力阵容不完整，请核对分段");
            }
            present[segment - 1] = true;
        }
    }

    private static boolean validPair(String json) {
        if (!JSONUtil.isTypeJSONArray(json)) {
            return false;
        }
        JSONArray ids = JSONUtil.parseArray(json);
        return ids.size() == 2 && ids.get(0) instanceof String first && !first.isBlank()
                && ids.get(1) instanceof String second && !second.isBlank() && !first.equals(second);
    }

    private static void validateSnapshotSegments(Object snapshot, List<GameScore> segments) {
        if (!(snapshot instanceof List<?> saved) || saved.size() != segments.size()) {
            throw new ConflictException(CONFLICTING_SEGMENTS);
        }
        for (int i = 0; i < segments.size(); i++) {
            GameScore score = segments.get(i);
            if (!(saved.get(i) instanceof Map<?, ?> split)
                    || !numberEquals(split.get("segmentNo"), score.getGameNo())
                    || !numberEquals(split.get("leftScore"), score.getLeftScore())
                    || !numberEquals(split.get("rightScore"), score.getRightScore())) {
                throw new ConflictException(CONFLICTING_SEGMENTS);
            }
        }
    }

    private static void validateHistoricalScores(List<MatchEvent> history, List<GameScore> segments, int baseScore) {
        List<MatchEvent> effectivePoints = new ArrayList<>();
        for (MatchEvent event : history) {
            JSONObject payload = parsePayload(event);
            String reason = payload.getStr("reason", "");
            switch (reason) {
                case "score" -> effectivePoints.add(event);
                case "side_switch", "segment_continue" -> { }
                case "undo" -> {
                    Object raw = payload.get("revertToSeq");
                    if (!(raw instanceof Number value) || !numberEquals(value, value.intValue())
                            || value.intValue() < 0 || value.intValue() >= event.getEventSeq()) {
                        throw new ConflictException(CONFLICTING_SEGMENTS);
                    }
                    while (!effectivePoints.isEmpty()
                            && effectivePoints.get(effectivePoints.size() - 1).getEventSeq() > value.intValue()) {
                        effectivePoints.remove(effectivePoints.size() - 1);
                    }
                    MatchEvent previousPoint = effectivePoints.isEmpty() ? null
                            : effectivePoints.get(effectivePoints.size() - 1);
                    Integer left = previousPoint == null ? Integer.valueOf(0) : previousPoint.getLeftScore();
                    Integer right = previousPoint == null ? Integer.valueOf(0) : previousPoint.getRightScore();
                    if (!Objects.equals(left, event.getLeftScore()) || !Objects.equals(right, event.getRightScore())) {
                        throw new ConflictException(CONFLICTING_SEGMENTS);
                    }
                }
                default -> throw new ConflictException(CONFLICTING_SEGMENTS);
            }
        }

        int left = 0;
        int right = 0;
        int segment = 1;
        for (MatchEvent event : effectivePoints) {
            int nextLeft = event.getLeftScore() == null ? -1 : event.getLeftScore();
            int nextRight = event.getRightScore() == null ? -1 : event.getRightScore();
            if (!Objects.equals(event.getGameNo(), segment)
                    || segment > segments.size() || nextLeft < left || nextRight < right
                    || (long) nextLeft - left + nextRight - right != 1) {
                throw new ConflictException(CONFLICTING_SEGMENTS);
            }
            left = nextLeft;
            right = nextRight;
            if (Math.max(left, right) == baseScore * segment) {
                if (!sameScore(segments.get(segment - 1), left, right)) {
                    throw new ConflictException(CONFLICTING_SEGMENTS);
                }
                segment++;
            }
        }
        if (segment <= segments.size()) {
            throw new ConflictException(CONFLICTING_SEGMENTS);
        }
    }

    private static JSONObject parsePayload(MatchEvent event) {
        try {
            return JSONUtil.parseObj(event.getPayloadJson());
        } catch (RuntimeException ex) {
            throw new ConflictException(CONFLICTING_SEGMENTS);
        }
    }

    private static boolean sameScore(GameScore result, Integer left, Integer right) {
        return result.getLeftScore().equals(left) && result.getRightScore().equals(right);
    }

    private static boolean numberEquals(Object value, int expected) {
        return value instanceof Number number && number.doubleValue() == expected;
    }

    private static String winner(int left, int right) {
        return left > right ? "left" : "right";
    }
}
