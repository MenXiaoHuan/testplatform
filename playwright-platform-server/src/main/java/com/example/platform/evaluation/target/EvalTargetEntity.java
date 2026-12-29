package com.example.platform.evaluation.target;

import com.example.platform.evaluation.common.TargetType;

import java.time.LocalDateTime;

/** 被评目标实体 —— 对应 eval_target 表。 */
public class EvalTargetEntity {
    private Long id;
    private Long spaceId;
    private String name;
    /** LLM_API / HTTP_AGENT / BUILTIN_AGENT / PYTHON_SCRIPT */
    private String targetType;
    /** 每种类型的配置 JSON（open-ai 格式 url/model/apiKey 等） */
    private String adapterConfig;
    private String runtimeOptions;
    /** Langfuse tracing 配置 JSON —— enabled / publicKeyRef / sessionIdExtraction */
    private String langfuseTracing;
    private String tags;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // ===== getters / setters =====
    public Long getId() { return id; }
    public void setId(Long v) { this.id = v; }
    public Long getSpaceId() { return spaceId; }
    public void setSpaceId(Long v) { this.spaceId = v; }
    public String getName() { return name; }
    public void setName(String v) { this.name = v; }
    public String getTargetType() { return targetType; }
    public void setTargetType(String v) { this.targetType = v; }
    public String getAdapterConfig() { return adapterConfig; }
    public void setAdapterConfig(String v) { this.adapterConfig = v; }
    public String getRuntimeOptions() { return runtimeOptions; }
    public void setRuntimeOptions(String v) { this.runtimeOptions = v; }
    public String getLangfuseTracing() { return langfuseTracing; }
    public void setLangfuseTracing(String v) { this.langfuseTracing = v; }
    public String getTags() { return tags; }
    public void setTags(String v) { this.tags = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime v) { this.createdAt = v; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime v) { this.updatedAt = v; }
}
