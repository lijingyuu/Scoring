package com.scoring.backend.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * AI 秩序册导入任务（V33，实施方案 §7）。
 * 一次上传 = 一条任务：类型/大小/页数/配额校验通过后进入 PARSING，产出草稿后 COMPLETED。
 * 文件本体不落库，存本地 data/import/，随草稿过期物理删除。
 */
@TableName("tournament_import_job")
public class TournamentImportJob {

    /** 待解析（上传校验通过，排队中） */
    public static final String STATUS_PENDING = "PENDING";
    /** 解析中（确定性解析） */
    public static final String STATUS_PARSING = "PARSING";
    /** 抽取中（LLM 调用进行；原 ImportJobService 内自持常量上移，V33 表 status 为 VARCHAR） */
    public static final String STATUS_EXTRACTING = "EXTRACTING";
    /** 已产出草稿 */
    public static final String STATUS_COMPLETED = "COMPLETED";
    /** 失败（error_code 区分 QUOTA/PARSE_FAILED/LLM_TIMEOUT 等；状态枚举 Phase 1 定稿） */
    public static final String STATUS_FAILED = "FAILED";

    public static final String DOC_TYPE_XLSX = "XLSX";
    public static final String DOC_TYPE_PDF = "PDF";

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private String userId;

    private String status;

    @TableField("doc_type")
    private String docType;

    @TableField("file_name")
    private String fileName;

    @TableField("file_hash")
    private String fileHash;

    @TableField("page_count")
    private Integer pageCount;

    @TableField("error_code")
    private String errorCode;

    /** 主力模型标识（历史列名 model_gl，V33；不改名，语义=llm.primary 槽位实际 model 串） */
    @TableField("model_gl")
    private String modelGl;

    /** 交叉模型标识（历史列名 model_ds，V33；不改名，语义=llm.crosscheck 槽位实际 model 串；crosscheck=none 时为 null） */
    @TableField("model_ds")
    private String modelDs;

    @TableField("prompt_version")
    private String promptVersion;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDocType() { return docType; }
    public void setDocType(String docType) { this.docType = docType; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getFileHash() { return fileHash; }
    public void setFileHash(String fileHash) { this.fileHash = fileHash; }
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
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
