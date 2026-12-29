package com.example.platform.evaluation.abtest;

import org.apache.ibatis.annotations.*;

import java.util.List;
import java.util.Optional;

@Mapper
public interface EvalAbExperimentMapper {

    @Insert("""
            insert into eval_ab_experiment (space_id, name, hypothesis, status, control_target_id, control_prompt_version_id,
                treatment_target_ids, treatment_prompt_version_ids, traffic_percentage, core_metrics, dataset_id, started_at)
            values (#{spaceId}, #{name}, #{hypothesis}, #{status}, #{controlTargetId}, #{controlPromptVersionId},
                #{treatmentTargetIds}, #{treatmentPromptVersionIds}, #{trafficPercentage}, #{coreMetrics}, #{datasetId}, #{startedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalAbExperimentEntity entity);

    @Select("""
            select id, space_id, name, hypothesis, status, control_target_id, control_prompt_version_id,
                   treatment_target_ids, treatment_prompt_version_ids, traffic_percentage, core_metrics, dataset_id,
                   started_at, finished_at, created_at, updated_at
            from eval_ab_experiment where id = #{id}
            """)
    @Results(id = "AbExperimentResultMap", value = {
        @Result(property = "id", column = "id", id = true),
        @Result(property = "spaceId", column = "space_id"),
        @Result(property = "name", column = "name"),
        @Result(property = "hypothesis", column = "hypothesis"),
        @Result(property = "status", column = "status"),
        @Result(property = "controlTargetId", column = "control_target_id"),
        @Result(property = "controlPromptVersionId", column = "control_prompt_version_id"),
        @Result(property = "treatmentTargetIds", column = "treatment_target_ids"),
        @Result(property = "treatmentPromptVersionIds", column = "treatment_prompt_version_ids"),
        @Result(property = "trafficPercentage", column = "traffic_percentage"),
        @Result(property = "coreMetrics", column = "core_metrics"),
        @Result(property = "datasetId", column = "dataset_id"),
        @Result(property = "startedAt", column = "started_at"),
        @Result(property = "finishedAt", column = "finished_at"),
        @Result(property = "createdAt", column = "created_at"),
        @Result(property = "updatedAt", column = "updated_at")
    })
    Optional<EvalAbExperimentEntity> findById(Long id);

    @Select("""
            select id, space_id, name, hypothesis, status, control_target_id, control_prompt_version_id,
                   treatment_target_ids, treatment_prompt_version_ids, traffic_percentage, core_metrics, dataset_id,
                   started_at, finished_at, created_at, updated_at
            from eval_ab_experiment where space_id = #{spaceId} order by id desc
            """)
    @ResultMap("AbExperimentResultMap")
    List<EvalAbExperimentEntity> listBySpace(Long spaceId);

    @Update("update eval_ab_experiment set status = #{status}, updated_at = current_timestamp where id = #{id}")
    int updateStatus(@Param("id") Long id, @Param("status") String status);

    /** 编辑实验配置（仅非 RUNNING 状态可改，由 Service 校验）。 */
    @Update("""
            update eval_ab_experiment
            set name = #{name}, hypothesis = #{hypothesis},
                control_target_id = #{controlTargetId}, control_prompt_version_id = #{controlPromptVersionId},
                treatment_target_ids = #{treatmentTargetIds}, treatment_prompt_version_ids = #{treatmentPromptVersionIds},
                traffic_percentage = #{trafficPercentage}, core_metrics = #{coreMetrics}, dataset_id = #{datasetId},
                updated_at = current_timestamp
            where id = #{id} and space_id = #{spaceId}
            """)
    int updateConfig(EvalAbExperimentEntity entity);

    /** 启动/重跑：进入 RUNNING 并刷新开始时间、清空结束时间。 */
    @Update("""
            update eval_ab_experiment
            set status = 'RUNNING', started_at = current_timestamp, finished_at = null, updated_at = current_timestamp
            where id = #{id} and space_id = #{spaceId} and status <> 'RUNNING'
            """)
    int markRunning(@Param("id") Long id, @Param("spaceId") Long spaceId);

    /** C15 同源护栏：统计空间内正在执行的实验数。 */
    @Select("select count(*) from eval_ab_experiment where space_id = #{spaceId} and status = 'RUNNING'")
    long countRunningBySpace(Long spaceId);

    @Select("select count(*) from eval_ab_experiment where space_id = #{spaceId} and name = #{name}")
    int countBySpaceAndName(@Param("spaceId") Long spaceId, @Param("name") String name);

    /** 按状态查询（用于重启后回收孤儿实验）。 */
    @Select("""
            select id, space_id, name, hypothesis, status, control_target_id, control_prompt_version_id,
                   treatment_target_ids, treatment_prompt_version_ids, traffic_percentage, core_metrics, dataset_id,
                   started_at, finished_at, created_at, updated_at
            from eval_ab_experiment where status = #{status}
            """)
    @ResultMap("AbExperimentResultMap")
    List<EvalAbExperimentEntity> listByStatus(String status);

    @Update("""
            update eval_ab_experiment set status = #{status}, finished_at = current_timestamp, updated_at = current_timestamp where id = #{id}
            """)
    int finish(@Param("id") Long id, @Param("status") String status);

    @Delete("delete from eval_ab_experiment where id = #{id}")
    int deleteById(Long id);
}
