package com.example.platform.evaluation.abtest;

import com.example.platform.common.ApiResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * A/B 实验 REST Controller —— 实验配置、启动 / 终止、逐样本结果与显著性分析。
 *
 * <p>实验执行采用配对设计：同一条评测集用例同时跑对照组与实验组，
 * 分析接口据此给出配对 t 检验的 t 值、p 值、置信区间与效应量。
 */
@RestController
@RequestMapping("/api/evaluation/ab-experiments")
public class AbExperimentController {

    private final AbExperimentService experimentService;
    private final AbExperimentOrchestrator orchestrator;

    public AbExperimentController(AbExperimentService experimentService,
                                  AbExperimentOrchestrator orchestrator) {
        this.experimentService = experimentService;
        this.orchestrator = orchestrator;
    }

    /** 当前空间下的实验列表（含变体、评测集与结果条数）。 */
    @GetMapping
    public ApiResponse<List<AbExperimentService.ExperimentDetail>> list(@RequestParam Long spaceId) {
        return ApiResponse.ok(experimentService.listDetails(spaceId));
    }

    /** 实验详情（补齐变体、评测集与已产出的结果条数）。 */
    @GetMapping("/{id}")
    public ApiResponse<AbExperimentService.ExperimentDetail> detail(@PathVariable Long id,
                                                                    @RequestParam Long spaceId) {
        return ApiResponse.ok(experimentService.detail(id, spaceId));
    }

    /** 新建实验（DRAFT）。 */
    @PostMapping
    public ApiResponse<EvalAbExperimentEntity> create(
            @RequestBody AbExperimentService.ExperimentRequest req) {
        return ApiResponse.ok(experimentService.create(req));
    }

    /** 编辑实验配置（执行中不可编辑）。 */
    @PutMapping("/{id}")
    public ApiResponse<EvalAbExperimentEntity> update(
            @PathVariable Long id,
            @RequestParam Long spaceId,
            @RequestBody AbExperimentService.ExperimentRequest req) {
        return ApiResponse.ok(experimentService.update(id, spaceId, req));
    }

    /** 删除实验及其全部结果（执行中不可删除）。 */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id, @RequestParam Long spaceId) {
        experimentService.delete(id, spaceId);
        return ApiResponse.ok(null);
    }

    /** 启动 / 重跑实验：清空上一次结果后异步执行。 */
    @PostMapping("/{id}/start")
    public ApiResponse<EvalAbExperimentEntity> start(@PathVariable Long id, @RequestParam Long spaceId) {
        return ApiResponse.ok(orchestrator.start(id, spaceId));
    }

    /** 终止执行中的实验，已产出的结果保留。 */
    @PostMapping("/{id}/cancel")
    public ApiResponse<Void> cancel(@PathVariable Long id, @RequestParam Long spaceId) {
        orchestrator.cancel(id, spaceId);
        return ApiResponse.ok(null);
    }

    /** 逐样本结果：每个变体的输出、得分、耗时、Token 与 Trace。 */
    @GetMapping("/{id}/results")
    public ApiResponse<List<AbExperimentService.SampleResultView>> results(@PathVariable Long id,
                                                                            @RequestParam Long spaceId) {
        return ApiResponse.ok(experimentService.results(id, spaceId));
    }

    /** 变体统计 + 配对 t 检验显著性分析。 */
    @GetMapping("/{id}/analysis")
    public ApiResponse<AbExperimentService.Analysis> analysis(@PathVariable Long id,
                                                              @RequestParam Long spaceId) {
        return ApiResponse.ok(experimentService.analysis(id, spaceId));
    }
}
