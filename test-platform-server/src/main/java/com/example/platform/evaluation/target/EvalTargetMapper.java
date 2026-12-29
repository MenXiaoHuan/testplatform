package com.example.platform.evaluation.target;

import org.apache.ibatis.annotations.*;

import java.util.List;
import java.util.Optional;

@Mapper
public interface EvalTargetMapper {

    @Insert("""
            insert into eval_target (space_id, name, target_type, adapter_config, runtime_options, langfuse_tracing, tags, status)
            values (#{spaceId}, #{name}, #{targetType}, #{adapterConfig}, #{runtimeOptions}, #{langfuseTracing}, #{tags}, #{status})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalTargetEntity entity);

    @Select("""
            select id, space_id, name, target_type, adapter_config, runtime_options, langfuse_tracing, tags, status, created_at, updated_at
            from eval_target where id = #{id}
            """)
    @Results(id = "EvalTargetResultMap", value = {
        @Result(property = "id", column = "id", id = true),
        @Result(property = "spaceId", column = "space_id"),
        @Result(property = "name", column = "name"),
        @Result(property = "targetType", column = "target_type"),
        @Result(property = "adapterConfig", column = "adapter_config"),
        @Result(property = "runtimeOptions", column = "runtime_options"),
        @Result(property = "langfuseTracing", column = "langfuse_tracing"),
        @Result(property = "tags", column = "tags"),
        @Result(property = "status", column = "status"),
        @Result(property = "createdAt", column = "created_at"),
        @Result(property = "updatedAt", column = "updated_at")
    })
    Optional<EvalTargetEntity> findById(Long id);

    @Select("""
            select id, space_id, name, target_type, adapter_config, runtime_options, langfuse_tracing, tags, status, created_at, updated_at
            from eval_target where space_id = #{spaceId} order by id desc
            """)
    @ResultMap("EvalTargetResultMap")
    List<EvalTargetEntity> listBySpace(Long spaceId);

    @Select("select count(*) from eval_target where space_id = #{spaceId} and name = #{name}")
    int countBySpaceAndName(Long spaceId, String name);

    @Update("""
            update eval_target set name = #{name}, target_type = #{targetType}, adapter_config = #{adapterConfig},
                                   runtime_options = #{runtimeOptions}, langfuse_tracing = #{langfuseTracing},
                                   tags = #{tags}, status = #{status}
            where id = #{id}
            """)
    int update(EvalTargetEntity entity);

    @Update("update eval_target set status = #{status} where id = #{id}")
    int updateStatus(Long id, String status);

    @Delete("delete from eval_target where id = #{id}")
    int deleteById(Long id);
}
