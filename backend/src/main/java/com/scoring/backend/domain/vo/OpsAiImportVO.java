package com.scoring.backend.domain.vo;

/** PUT /users/{id}/ai-import 的返回：资格四字段最新值（契约 B-Users） */
public class OpsAiImportVO {

    private Boolean aiImportEnabled;
    /** yyyy-MM-dd HH:mm:ss，null = 长期 */
    private String aiImportExpiresAt;
    /** yyyy-MM-dd HH:mm:ss，仅 enabled=true 的那次写入 */
    private String aiImportGrantedAt;
    private String aiImportNote;

    public Boolean getAiImportEnabled() { return aiImportEnabled; }
    public void setAiImportEnabled(Boolean aiImportEnabled) { this.aiImportEnabled = aiImportEnabled; }
    public String getAiImportExpiresAt() { return aiImportExpiresAt; }
    public void setAiImportExpiresAt(String aiImportExpiresAt) { this.aiImportExpiresAt = aiImportExpiresAt; }
    public String getAiImportGrantedAt() { return aiImportGrantedAt; }
    public void setAiImportGrantedAt(String aiImportGrantedAt) { this.aiImportGrantedAt = aiImportGrantedAt; }
    public String getAiImportNote() { return aiImportNote; }
    public void setAiImportNote(String aiImportNote) { this.aiImportNote = aiImportNote; }
}
