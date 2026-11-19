package com.scoring.backend.service.tournamentimport.llm;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * OpenAI 兼容 chat/completions 的一条消息。
 * 支持两种 content 形态（与官方 API 对齐）：
 * ① 纯文本：content 为字符串；
 * ② 多模态 blocks：content 为块数组（text / image_url），image_url 传 Base64 Data URL，
 *    为 P2 扫描件解析预留（GLM-5.3-Flash 原生多模态，spike §一）。
 * 序列化由 {@link #toRequestMap()} 产出，LlmChatClient 统一交给 Jackson 写出。
 */
public final class ChatMessage {

    public enum Role {
        SYSTEM, USER, ASSISTANT
    }

    private final Role role;
    /** 纯文本 content（与 blocks 二选一） */
    private final String text;
    /** 多模态 content 块（与 text 二选一） */
    private final List<ContentBlock> blocks;

    private ChatMessage(Role role, String text, List<ContentBlock> blocks) {
        this.role = role;
        this.text = text;
        this.blocks = blocks;
    }

    public static ChatMessage system(String text) {
        return new ChatMessage(Role.SYSTEM, requireNonBlank(text, "text"), null);
    }

    public static ChatMessage user(String text) {
        return new ChatMessage(Role.USER, requireNonBlank(text, "text"), null);
    }

    public static ChatMessage assistant(String text) {
        return new ChatMessage(Role.ASSISTANT, requireNonBlank(text, "text"), null);
    }

    /** 多模态消息：blocks 至少一个（text / image_url 任意组合） */
    public static ChatMessage user(List<ContentBlock> blocks) {
        if (blocks == null || blocks.isEmpty()) {
            throw new IllegalArgumentException("multimodal message requires at least one content block");
        }
        return new ChatMessage(Role.USER, null, List.copyOf(blocks));
    }

    public boolean isMultimodal() {
        return blocks != null;
    }

    public Role getRole() {
        return role;
    }

    public String getText() {
        return text;
    }

    public List<ContentBlock> getBlocks() {
        return blocks;
    }

    /** 序列化为请求体 messages[] 中的一项 */
    public Map<String, Object> toRequestMap() {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("role", role.name().toLowerCase(Locale.ROOT));
        if (blocks != null) {
            map.put("content", blocks.stream().map(ContentBlock::toRequestMap).toList());
        } else {
            map.put("content", text);
        }
        return map;
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("ChatMessage " + field + " must not be blank");
        }
        return value;
    }

    /** 多模态内容块类型 */
    public enum BlockType {
        TEXT, IMAGE_URL
    }

    /**
     * 内容块：text 或 image_url。
     * image_url 传图片 URL 或 Base64 Data URL（data:image/png;base64,...）。
     */
    public static final class ContentBlock {

        private final BlockType type;
        private final String text;
        private final String imageUrl;

        private ContentBlock(BlockType type, String text, String imageUrl) {
            this.type = type;
            this.text = text;
            this.imageUrl = imageUrl;
        }

        public static ContentBlock text(String text) {
            requireNonBlank(text, "block text");
            return new ContentBlock(BlockType.TEXT, text, null);
        }

        /** Base64 Data URL（P2 扫描件预留）或图片 URL */
        public static ContentBlock imageDataUrl(String dataUrl) {
            requireNonBlank(dataUrl, "image url");
            if (!dataUrl.startsWith("data:") && !dataUrl.startsWith("http://") && !dataUrl.startsWith("https://")) {
                throw new IllegalArgumentException("image url must be a data: URL or http(s) URL: " + dataUrl);
            }
            return new ContentBlock(BlockType.IMAGE_URL, null, dataUrl);
        }

        public BlockType getType() {
            return type;
        }

        public String getText() {
            return text;
        }

        public String getImageUrl() {
            return imageUrl;
        }

        /** 序列化为 content[] 中的一个块 */
        public Map<String, Object> toRequestMap() {
            if (type == BlockType.TEXT) {
                return Map.of("type", "text", "text", text);
            }
            return Map.of("type", "image_url", "image_url", Map.of("url", imageUrl));
        }
    }
}
