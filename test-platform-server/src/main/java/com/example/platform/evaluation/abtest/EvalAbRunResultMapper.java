package com.example.platform.evaluation.abtest;

import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface EvalAbRunResultMapper {

    @Insert("""
            insert into eval_ab_run_result (experiment_id, input_text, control_output, treatment_outputs,
                control_scores, treatment_scores, langfuse_trace_ids, prompt_versions_used)
            values (#{experimentId}, #{inputText}, #{controlOutput}, #{treatmentOutputs},
                #{controlScores}, #{treatmentScores}, #{langfuseTraceIds}, #{promptVersionsUsed})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalAbRunResultEntity entity);

    @Select("select count(*) from eval_ab_run_result where experiment_id = #{experimentId}")
    long countByExperiment(@Param("experimentId") Long experimentId);

    /** 逐样本结果（含输出、评分、Trace），按写入顺序返回。 */
    @Select("""
            select id, experiment_id, input_text, control_output, treatment_outputs,
                   control_scores, treatment_scores, langfuse_trace_ids, prompt_versions_used, created_at
            from eval_ab_run_result where experiment_id = #{experimentId} order by id asc
            """)
    @Results(id = "AbRunResultResultMap", value = {
        @Result(property = "id", column = "id", id = true),
        @Result(property = "experimentId", column = "experiment_id"),
        @Result(property = "inputText", column = "input_text"),
        @Result(property = "controlOutput", column = "control_output"),
        @Result(property = "treatmentOutputs", column = "treatment_outputs"),
        @Result(property = "controlScores", column = "control_scores"),
        @Result(property = "treatmentScores", column = "treatment_scores"),
        @Result(property = "langfuseTraceIds", column = "langfuse_trace_ids"),
        @Result(property = "promptVersionsUsed", column = "prompt_versions_used"),
        @Result(property = "createdAt", column = "created_at")
    })
    List<EvalAbRunResultEntity> listByExperiment(@Param("experimentId") Long experimentId);

    /** 重跑前清空上一次的结果。 */
    @Delete("delete from eval_ab_run_result where experiment_id = #{experimentId}")
    int deleteByExperiment(@Param("experimentId") Long experimentId);

    @Select("""
            select control_scores, treatment_scores from eval_ab_run_result
            where experiment_id = #{experimentId} order by id desc limit #{limit}
            """)
    List<EvalAbRunResultEntity> listScoresByExperiment(@Param("experimentId") Long experimentId,
                                                       @Param("limit") int limit);
}
