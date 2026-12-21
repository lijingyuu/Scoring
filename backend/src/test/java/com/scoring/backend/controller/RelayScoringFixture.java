package com.scoring.backend.controller;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class RelayScoringFixture {
    private RelayScoringFixture() {
    }

    static List<Map<String, Object>> leftWins60To35(ObjectMapper mapper) throws Exception {
        var events = new ArrayList<Map<String, Object>>();
        var splits = new ArrayList<Map<String, Integer>>();
        int[] rightTargets = {3, 9, 15, 22, 28, 35};
        int left = 0;
        int right = 0;
        Map<String, Object> previous = Map.of();
        for (int segment = 1; segment <= 6; segment++) {
            int target = segment * 10;
            while (left < target) {
                // 头两分先给左方，允许续裁测试先发送真实的 1:0 和 2:0。
                boolean leftScored = left < 2 || right == rightTargets[segment - 1];
                if (leftScored) left++; else right++;
                if (left == target) {
                    splits.add(Map.of("segmentNo", segment, "leftScore", left, "rightScore", right));
                }
                previous = append(mapper, events, previous, splits, segment, left, right,
                        leftScored ? "left" : "right", "score", left == target && segment < 6,
                        left == target && segment == 6);
            }
            if (segment < 6) {
                previous = append(mapper, events, previous, splits, segment + 1, left, right,
                        "left", segment % 2 == 0 ? "segment_continue" : "side_switch", false, false);
            }
        }
        return events;
    }

    static Map<String, Object> append(ObjectMapper mapper, List<Map<String, Object>> events,
                                      Map<String, Object> previous, List<Map<String, Integer>> splits,
                                      int segment, int left, int right, String side, String reason,
                                      boolean pending, boolean ended) throws Exception {
        boolean swapped = Boolean.TRUE.equals(previous.get("sidesSwapped")) ^ "side_switch".equals(reason);
        var runtime = Map.<String, Object>of("currentSegmentNo", segment, "currentGameNo", segment,
                "leftScore", left, "rightScore", right, "serveSide", side, "lastScoredSide", side,
                "segmentSwitchPending", pending, "matchEnded", ended, "sidesSwapped", swapped,
                "segmentScores", List.copyOf(splits));
        var payload = new java.util.LinkedHashMap<String, Object>();
        payload.put("reason", reason);
        payload.put("runtime", runtime);
        payload.put("prevRuntime", previous.isEmpty() ? null : previous);
        if ("score".equals(reason)) payload.put("scoringSide", side);
        events.add(Map.of("eventSeq", events.size() + 1, "eventType", "score_snapshot", "gameNo", segment,
                "leftScore", left, "rightScore", right, "serveSide", side,
                "payloadJson", mapper.writeValueAsString(payload)));
        return runtime;
    }
}
