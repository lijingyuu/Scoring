package com.scoring.backend.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.test.web.servlet.ResultActions;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * 小程序 2.4.4 契约快照工具：把 MockMvc 响应（HTTP 状态码 + 响应体 JSON）以确定性
 * 序列化（键排序 + 2 空格缩进 + LF）落盘为 golden，或与 golden 全文比对。
 *
 * <p>写法对齐仓库既有 {@code ExtractionOrchestratorGoldenTest}：</p>
 * <ul>
 *   <li>写入模式：{@code mvn test -Dtest='Mp244*' -Dcontract.write=true}
 *       把当前输出写到 {@code src/test/resources/contract/mp-2.4.4/<golden>.json}
 *       （相对 Maven 工作目录 backend/）并直接通过；</li>
 *   <li>比对模式（默认）：读取 classpath 资源做字符串全等比对，不一致时给出首个差异行号
 *       与逐行差异（最多 60 处）。</li>
 * </ul>
 *
 * <p>归一化规则（对 expected 与 actual 双侧同样应用，见 {@link #normalize(String)}）：
 * 服务端生成的值在比对前统一替换为占位符——时间戳 → {@code <ts>}、
 * 32 位十六进制 UUID（抽签生成的比赛 id）→ {@code <id>}、
 * 16~20 位十进制字符串（雪花 id，如创建赛事返回的 tournamentId）→ {@code <id>}。</p>
 */
public final class ContractSnapshots {

    /** golden 快照目录（Maven 工作目录 = backend/） */
    private static final Path GOLDEN_DIR = Paths.get("src", "test", "resources", "contract", "mp-2.4.4");

    /** classpath 资源前缀（与 GOLDEN_DIR 对应） */
    private static final String GOLDEN_RESOURCE_PREFIX = "/contract/mp-2.4.4/";

    private static final JsonMapper GOLDEN_MAPPER = JsonMapper.builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build();

    private ContractSnapshots() {
    }

    /** 把响应（status + body）写入/比对 golden。 */
    public static void snapshot(ResultActions actions,
                                String goldenName) throws Exception {
        byte[] content = actions.andReturn().getResponse().getContentAsByteArray();
        String rawBody = new String(content, StandardCharsets.UTF_8);
        int status = actions.andReturn().getResponse().getStatus();

        ObjectNode payload = GOLDEN_MAPPER.createObjectNode();
        payload.put("status", status);
        payload.set("body", sortFields(GOLDEN_MAPPER.readTree(rawBody.isEmpty() ? "null" : rawBody)));
        String actual = normalize(GOLDEN_MAPPER.writeValueAsString(payload)).replace("\r\n", "\n") + "\n";

        if ("true".equals(System.getProperty("contract.write"))) {
            Path target = GOLDEN_DIR.resolve(goldenName + ".json");
            Files.createDirectories(target.getParent());
            Files.writeString(target, actual, StandardCharsets.UTF_8);
            return;
        }
        String expected;
        try (InputStream in = ContractSnapshots.class.getResourceAsStream(GOLDEN_RESOURCE_PREFIX + goldenName + ".json")) {
            if (in == null) {
                throw new AssertionError("golden 资源缺失：contract/mp-2.4.4/" + goldenName
                        + ".json（先用 mvn test -Dtest='Mp244*' -Dcontract.write=true 生成）");
            }
            expected = normalize(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (!expected.equals(actual)) {
            fail(goldenDiffMessage(expected, actual));
        }
    }

    /**
     * 归一化服务端生成的非确定值（对 expected 与 actual 同样应用）：
     * <ul>
     *   <li>{@code yyyy-MM-dd HH:mm:ss} 与 ISO {@code yyyy-MM-dd'T'HH:mm:ss}（含小数秒）→ {@code <ts>}</li>
     *   <li>32 位十六进制 UUID 字符串（BracketEngine/RoundRobinEngine 抽签生成的比赛 id）→ {@code <id>}</li>
     *   <li>16~20 位十进制字符串（MyBatis-Plus ASSIGN_ID 雪花 id，如 POST /tournaments 的 tournamentId）→ {@code <id>}</li>
     * </ul>
     * 纯数据字段（人名、比分等）不受影响：seed 数据不含 32 hex / 16~20 位纯数字串。
     */
    static String normalize(String canonicalJson) {
        return canonicalJson
                .replaceAll("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?", "<ts>")
                .replaceAll("\"[0-9a-f]{32}\"", "\"<id>\"")
                .replaceAll("\"\\d{16,20}\"", "\"<id>\"");
    }

    /** 递归对 ObjectNode 的字段按名排序（数组顺序是契约语义的一部分，保持不动）。 */
    private static JsonNode sortFields(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            obj.fields().forEachRemaining(entry -> sorted.put(entry.getKey(), entry.getValue()));
            ObjectNode out = GOLDEN_MAPPER.createObjectNode();
            sorted.forEach((key, value) -> out.set(key, sortFields(value)));
            return out;
        }
        if (node instanceof ArrayNode arr) {
            ArrayNode out = GOLDEN_MAPPER.createArrayNode();
            arr.forEach(item -> out.add(sortFields(item)));
            return out;
        }
        return node;
    }

    /** 逐行比对，标出首个差异行号，随后列出前 60 处差异的行号与内容 */
    private static String goldenDiffMessage(String expected, String actual) {
        String[] expectedLines = expected.split("\n", -1);
        String[] actualLines = actual.split("\n", -1);
        int firstDiff = -1;
        List<String> diffs = new ArrayList<>();
        int max = Math.max(expectedLines.length, actualLines.length);
        for (int i = 0; i < max; i++) {
            String e = i < expectedLines.length ? expectedLines[i] : "<缺失>";
            String a = i < actualLines.length ? actualLines[i] : "<缺失>";
            if (!e.equals(a)) {
                if (firstDiff < 0) {
                    firstDiff = i + 1;
                }
                if (diffs.size() < 60) {
                    diffs.add("  行 " + (i + 1) + " expected: " + e + "\n  行 " + (i + 1) + " actual  : " + a);
                }
            }
        }
        return "契约 golden 快照与当前输出不一致（首个差异行 " + firstDiff + "，expected " + expectedLines.length
                + " 行 / actual " + actualLines.length + " 行，最多展示 60 处差异）\n"
                + "若为有意的契约加法（新增可选字段），请 review 后用 -Dcontract.write=true 重新生成；\n"
                + "禁止改名/删除/改语义/改状态码/改错误文案（小程序 2.4.4 直接 toast message）\n"
                + String.join("\n", diffs);
    }
}
