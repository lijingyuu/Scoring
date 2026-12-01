package com.scoring.backend.domain.vo;

/** 运维 AI 导入任务列表项（契约 B-Users，只读） */
public class OpsAiJobVO {

    private Long id;
    private String userId;
    private String userNickname;
    private String status;
    private String docType;
    private String fileName;
    private Integer pageCount;
    private String errorCode;
    /** 主力模型标识（历史列名 model_gl） */
    private String modelGl;
    /** 交叉模型标识（历史列名 model_ds） */
    private String modelDs;
    private String promptVersion;
    private String createdAt;
    private String updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getUserNickname() { return userNickname; }
    public void setUserNickname(String userNickname) { this.userNickname = userNickname; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDocType() { return docType; }
    public void setDocType(String docType) { this.docType = docType; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public Integer getPageCount() { return pageCount; }
    public void setPageCount(Integer pageCount) { this.pageCount = pageCount; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getModelGl() { return modelGl; }
    public void setModelGl(String modelGl) { this.modelGl = modelGl; }
    public String getModelDs() { return modelDs; }
    public void setModelDs(String modelDs) { this.modelDs = modelDs; }
    public String getPromptVersion() { return promptVersion; }
    public void setPromptVersion(String promptVersion) { this.promptVersion = promptVersion; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
