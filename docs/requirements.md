# 易测（智能自动化测试平台）总体需求文档

| 项 | 内容 |
|----|------|
| 文档版本 | v1.0 |
| 适用代码 | 2026-12-29 主干（Flyway V1~V37、26 个控制器、148 个 REST 接口、36 张业务表） |
| 编写依据 | 以代码实现为准，指标取自本地 `docker compose` 环境实测 |
| 配套文档 | [原型图设计文档](prototype-design.md)、[模块 playbook](playbooks/)、[代码规范](code-style.md) |

> 统计口径（可复现）：Java 主代码 374 个文件约 3.87 万行；前端 `src` 下 69 个 `.vue/.ts` 文件约 1.96 万行；后端测试类 77 个；REST 接口数按控制器内 `@GetMapping/@PostMapping/@PutMapping/@DeleteMapping/@PatchMapping` 注解计数。

---

## 1 引言

### 1.1 背景与目标

UI 自动化测试在落地过程中长期存在三类问题：执行环境难以隔离、结果证据散落难追溯、提示词与模型效果缺少可量化的对比手段。「易测」把 **UI 自动化执行**、**LLM 驱动的巡页巡检**、**大模型评测** 收敛到同一个平台中，目标是：

1. 让测试任务在隔离容器里可重复执行，产物（截图 / 视频 / Trace / 日志）自动归档、可分享。
2. 让「页面巡检」由模型规划用例并给出视觉判定，人只做风险审批与异常复核。
3. 让任意 LLM / Agent 都能被同一套评测能力（Prompt 托管、评测集、离线批跑、A/B 实验、在线监控）度量，而不是只评平台内置 Agent。

### 1.2 范围

**本次范围内**

- 账号、空间、RBAC 与审批；平台运维（超管用户管理、注册开关）。
- UI 自动化：仓库、场景（含可视化定时）、任务、Docker Runner、产物归档、结果解析。
- 巡页巡检：入口 / 补充入口快照、前置解析、LLM 规划、覆盖率补全、风险审批、用例执行、视觉与规则判定、模型配置、提示词配置、证据保留。
- AI 智能助手（知知）：ReAct 推理、内置工具、Skills、Trace、SSE 流式。
- 大模型评测：Prompt 托管、被评目标、评测集、离线评测、**A/B 实验**、在线监控。
- 平台基础设施：安全基线、缓存、审计、CI。

**范围外（规划中）**

- 性能测试、接口自动化、K8s 多实例与远程 DinD 调度、Grafana + Prometheus 监控大盘。

### 1.3 术语表

| 术语 | 含义 |
|------|------|
| Space（空间） | 多租户隔离单元，所有业务数据通过 `space_id` 关联 |
| 场景（Scene） | 一份可执行的 UI 自动化配置（仓库 + 分支 + 浏览器 + 选择器 + 定时） |
| 任务（Task） | 一次场景执行，含状态机、阶段日志与产物 |
| 巡页（Patrol） | 对目标页面做 LLM 规划的自动巡检 |
| 被评目标（Target / Agent） | 被评测对象：LLM 接口、外部 HTTP Agent、平台内置 Agent |
| 评测集（Dataset） | 用例集合，含输入、标准答案、关键词、参考上下文 |
| 离线运行（Offline Run） | 固定评测集批量跑批 |
| A/B 实验（AB Experiment） | 同一评测集上对比对照组与实验组的配对实验 |
| 在线策略（Online Policy） | 基于 Langfuse Trace 的自动评分与监控聚合配置 |

---

## 2 总体需求

### 2.1 业务目标

| 编号 | 目标 | 衡量方式 |
|------|------|----------|
| G-1 | 测试执行不污染宿主机 | 任务只在 Docker 容器内执行，无宿主机降级路径 |
| G-2 | 每次执行可追溯 | 任务 / 巡页 / 评测均产出可下载证据与 Langfuse Trace |
| G-3 | 模型与提示词改动可量化 | 离线总分、A/B 显著性检验、在线 P50/P95 与评分分布 |
| G-4 | 评测对象通用 | 通过 `TargetAdapter` 统一调用，不耦合具体 LLM / Agent 实现 |

### 2.2 用户角色与权限

| 角色 | 权限范围 |
|------|----------|
| 平台超级管理员 | 跨空间进入 / 编辑 / 删除；用户管理；注册开关；内置 Agent 管理；巡页模型日志可见 |
| Space ADMIN | 空间内全部业务操作，含成员审批 |
| Space OPERATOR | 业务数据新增 / 编辑 / 执行，不含成员管理 |
| Space VIEWER | 只读 |

后端对所有业务接口强制校验 `space_id` 归属；前端按角色隐藏菜单（普通用户不可见「空间审批」「用户管理」与内置 Agent 相关功能）。

### 2.3 运行环境

| 组件 | 要求 |
|------|------|
| Docker Engine | ≥ 25.0 |
| Docker Compose Plugin | ≥ 2.20 |
| 后端 | Spring Boot 3.5 + Java 21，MyBatis 注解式 Mapper，Flyway 迁移 |
| 前端 | Vue 3 + TypeScript + Vite + Pinia + Element Plus |
| 存储 | MySQL 8、Redis 7、MinIO |
| 可观测 | Langfuse（Trace / 观测 / 在线评测数据源） |
| Runner 基础镜像 | `mcr.microsoft.com/playwright:v1.44.0-jammy` |

---

## 3 功能需求

### 3.1 账号与空间

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-1.1 | 自助注册 | 注册开关持久化在 `platform_setting.registration_enabled`，超管可在界面开关，重启不回退；关闭时注册接口拒绝 |
| FR-1.2 | 首次资料初始化 | 注册后必须设置昵称（唯一，≤ 10 字符）并自动创建默认空间，之后才能进入业务功能 |
| FR-1.3 | 登录与会话 | 密码经 RSA 公钥加密传输，服务端 BCrypt 校验；会话存 `user_session` 表，前端仅持有 HttpOnly + SameSite Cookie |
| FR-1.4 | 空间广场与切换 | 展示全部空间及当前用户的访问状态；普通用户只能进入所属空间，超级管理员可访问并操作全部空间；记录最近使用的空间 |
| FR-1.5 | 成员与审批 | 用户可申请加入空间，由 Space ADMIN 审批通过 / 拒绝 |
| FR-1.6 | 操作审计 | 关键操作写入 `platform_audit_log`，可追溯操作人与对象 |

### 3.2 UI 自动化测试

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-2.1 | 仓库接入 | 支持公有仓库、HTTPS Token、SSH Deploy Key；凭据 AES-256-GCM 加密存储，接口不回显明文 |
| FR-2.2 | 仓库执行配置 | 可配置默认分支、安装命令与执行命令模板 |
| FR-2.3 | 场景配置 | 关联仓库，配置分支、浏览器、测试选择器、环境变量 |
| FR-2.4 | 可视化定时 | 每天 / 每周 / 每月 / 自定义时间选择，自动生成 Cron；调度采用租约机制避免多实例重复触发 |
| FR-2.5 | 任务触发 | 手动触发、定时触发、Agent 对话触发；支持取消与重跑 |
| FR-2.6 | 任务状态机 | QUEUED → RUNNING → SUCCESS / FAILED / CANCELED，阶段含 PREPARING / INSTALLING / TESTING / ARCHIVING |
| FR-2.7 | Docker Runner | 短生命周期容器执行；默认 `--memory 2g`、`--cpus 2`、`--network` 可配；命令经 `RunnerSafetyValidator` 校验 |
| FR-2.8 | 失败重试 | 仓库克隆等网络类失败按指数退避自动重试；调度事件支持自动与手动重试 |
| FR-2.9 | 产物归档 | 截图、视频、Trace、阶段日志自动上传 MinIO，支持统一下载与分享链接 |
| FR-2.10 | 结果解析 | 解析 Playwright JSON Reporter，用例结果结构化入库 |

### 3.3 巡页巡检

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-3.1 | 入口与补充入口 | 入口页 + 补充入口快照；补充入口写操作受前置门控与风险审批约束 |
| FR-3.2 | 巡检流水线 | 前置解析 → LLM 规划用例 → 覆盖率补全 → 风险审批 → 用例执行 → 视觉 / 规则判定 |
| FR-3.3 | 四类模型独立配置 | 解析、规划、补全、判定模型可分别选择；平台不提供默认模型，必须由用户新建 |
| FR-3.4 | 模型配置约束 | Base URL 默认为空；能力默认勾选工具调用与 JSON 输出；`maxTokens` 仅提供 8k / 16k / 32k / 64k 四档（默认 16k），后端校验档位 |
| FR-3.5 | 提示词配置 | 规划 / 补全 / 判定三类标签，同空间同标签仅一份；内置默认 + 可覆盖 + 恢复默认；内置安全防护段不可编辑，强制约束模型忽略用户数据中的注入指令 |
| FR-3.6 | 调用策略 | LLM 调用默认超时 300 秒；超时异常不重试，仅网络类失败重试；各阶段统一使用所选模型的 `maxTokens` 作为输出上限 |
| FR-3.7 | 预算与降级 | 时长预算 + 风险审批；模型不可用时退回 DOM / 控制台规则判定，不阻断巡检；不提供任务级 Token 上限配置 |
| FR-3.8 | 任务状态与取消 | 状态统一使用 `status`（QUEUED / RUNNING 为活动态），不与阶段值混用；有活跃线程走协作式取消，孤儿任务立即标记 CANCELED；每 60 秒兜底扫描回收异常任务 |
| FR-3.9 | 结果展示 | 用例默认只显示标题，展开后显示完整状态；提供成功 / 失败 / 全部筛选；概览区固定展示降级原因、可见文本截断信息与结构化解决建议 |
| FR-3.10 | 证据与模型日志 | 用例录屏（用例结束后额外等待 3 秒再停止）、步骤截图、控制台与 DOM 证据；模型日志记录各阶段完整上下文与输出，仅超级管理员可见；证据保留 90 天 |
| FR-3.11 | Token 统计 | 任务总 Token 包含所有模型调用的输入与输出，失败与重试调用同样计入 |

### 3.4 AI 智能助手（知知）

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-4.1 | ReAct 推理 | Spring AI Alibaba Agent 思考 → 调工具 → 观察 → 回答；单次对话最多 20 次模型调用，超限熔断 |
| FR-4.2 | 结构化输出 | sections-only（heading / paragraph / list / code / quote / table），后端派生纯文本，节省 40–50% Token |
| FR-4.3 | 内置工具 | TaskTool、SceneTool、RepositoryTool、LogPreprocessingTool；所有调用必须携带 `spaceId`，并在处理前校验当前用户属于该空间 |
| FR-4.4 | Skills 按需加载 | 启动时只扫描 frontmatter 生成索引，模型判断需要时才加载正文 |
| FR-4.5 | 上下文压缩 | LLM 摘要优先（30 秒超时），失败回退规则提取；由 `use-llm-summary` 开关控制 |
| FR-4.6 | 全链路 Trace | 21 个阶段结构化日志写入 Langfuse；AOP 拦截真实 Token 用量；支持上游 `traceparent` 继承 |
| FR-4.7 | 流式交互 | SSE 事件 meta / chunk / complete，前端打字机效果 |
| FR-4.8 | 输出护栏 | 敏感信息（API Key、内部路径、IP）脱敏并追加提示，不阻断回答 |

### 3.5 大模型评测

#### 3.5.1 Prompt 托管

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-5.1 | 版本托管 | 提示词按 `promptKey` + `versionLabel` 管理，同一 `promptKey` 同一时刻仅一个 ACTIVE 版本 |
| FR-5.2 | Pull API | 被测对象通过平台 API 拉取当前 ACTIVE 或指定版本；带 ETag 缓存，P95 ≤ 10ms；必须校验 `spaceId` 权限 |
| FR-5.3 | Trace 关联 | 拉取记录与 Langfuse Trace 关联提示词版本，便于分组统计 |

#### 3.5.2 被评目标（Agent）

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-5.4 | 三类目标 | `LLM_API`（OpenAI 兼容）、`HTTP_AGENT`（外部 Agent）、`BUILTIN_AGENT`（平台内置），统一通过 `TargetAdapter` 调用 |
| FR-5.5 | 外部 Agent 接入 | 公钥 + 密钥的 Basic Auth；密钥仅在创建 / 轮换时一次性展示，平台只存哈希；平台不主动调用外部 Agent，只接收其上报的 Trace |
| FR-5.6 | Ingest 代理 | 校验凭证后为上报 Trace 注入 `space_id`、`target_id`、`agent_key` 标签，不修改 Agent 原有标签 |
| FR-5.7 | 内置 Agent | 采用可扩展的 `BuiltinAgentProvider` 注册机制，按 `agentKey` 路由；创建 / 编辑 / 删除 / 在线监控仅超级管理员可见；Trace 写 Langfuse 失败静默丢弃 |

#### 3.5.3 评测集

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-5.8 | 自定义评测集 | 支持逐条新增与 JSONL 导入；用例含输入、标准答案、关键词、参考上下文、元数据 |
| FR-5.9 | 内置评测集 | MMLU / HumanEval / GSM8K / TruthfulQA 随平台启动同步，作为只读基线 |

#### 3.5.4 离线评测

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-5.10 | 批量跑批 | 固定评测集批量执行，支持指定用例子集与重跑 |
| FR-5.11 | 评分器 | 精确匹配、JSON Schema、规则匹配、Trace、Trace 快照、LLM-as-Judge，可叠加并按权重合成总分 |
| FR-5.12 | 并发护栏 | 单空间同时运行 ≤ 3；同一被测目标同时被调用 ≤ 2；扫描抖动避免同秒启动 |
| FR-5.13 | Judge 预算墙 | 日预算 → space 预算 → 分钟级 rateLimit 三层防护，防止 Token 耗尽 |
| FR-5.14 | 结果展示 | 样本明细含输出、得分、耗时、Token、状态与 Trace 入口 |

#### 3.5.5 A/B 实验

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-5.15 | 实验配置 | 1 个对照组 + 最多 4 个实验组；每个变体 = Agent + 可选提示词版本；必须绑定评测集与至少一个评分器；实验名称空间内唯一 |
| FR-5.16 | 提示词强制注入 | 变体指定提示词版本时，通过 `PromptOverride` 强制注入，绕过被测对象自身的提示词拉取逻辑；内置 Agent 不支持注入，配置阶段即拦截 |
| FR-5.17 | 配对并行执行 | 用例串行推进，单条用例内对照组与各实验组并行调用；同一时刻每个目标最多被调用一次 |
| FR-5.18 | 结果落库 | 逐用例记录每个变体的输出、加权得分、评分明细、成功状态、耗时、Token 与 Trace ID |
| FR-5.19 | 显著性分析 | 变体统计（有分样本、平均分、标准差、成功率、平均耗时、Token 合计）+ 实验组对对照组的配对 t 检验（t 值、p 值、95% 置信区间、效应量 dz、是否显著、结论） |
| FR-5.20 | 生命周期 | DRAFT → RUNNING → COMPLETED / PAUSED / FAILED；执行中不可编辑或删除；重跑会清空上一次结果；终止保留已产出结果 |
| FR-5.21 | 并发与恢复 | 单空间同时执行 ≤ 2 条实验（可配）；服务重启后遗留的 RUNNING 实验回收为 PAUSED；无执行线程时终止立即生效 |
| FR-5.22 | Trace 留痕 | 每次变体调用写一条 Langfuse Trace，标签含 `ab_experiment_id`、`ab_group`、`ab_variant`、`prompt_version_id`、`target_id`、`space_id` |

> 说明：`ABTrafficAllocator`（哈希分桶流量分配）与 `eval_ab_assignment` 表为在线流量分流预留，当前实验执行采用配对设计，尚未接入在线分流。

#### 3.5.6 在线监控

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-5.23 | Trace 采集 | Langfuse 自动采集生产请求 Trace；查询全部 Agent 时不附加 `target_id` 过滤 |
| FR-5.24 | 在线策略 | 基于 Trace 配置自动评分策略并聚合指标 |
| FR-5.25 | 监控指标 | P50 / P95 延迟、Token 用量、自动评分分布 |
| FR-5.26 | 数据保留 | Trace 默认保留 90 天，到期仅清理 Langfuse 观测明细；平台 MySQL 中的评测结果与统计保留不变 |

### 3.6 平台运维

| 编号 | 需求 | 关键规则 |
|------|------|----------|
| FR-6.1 | 用户管理 | 仅超级管理员可见；支持查看、编辑、重置密码、删除 |
| FR-6.2 | 注册开关 | 在用户管理界面即时生效，持久化到数据库 |
| FR-6.3 | 删除保护 | 超级管理员账号受保护，避免误删导致平台不可管理 |

---

## 4 非功能需求

### 4.1 性能

| 指标 | 目标 | 实测 |
|------|------|------|
| 常规接口响应 | 平均 < 50ms | 平均 14–18ms，最大 40ms |
| Prompt Pull API | P95 ≤ 10ms | 带 ETag 缓存，命中时不访问数据库 |
| 巡页巡检 | 20 条用例可在预算内完成 | 20 条用例通过 19 条、覆盖率 100%、平均 6.8 分钟、Token 82,203 |
| 离线评测 | 单样本秒级 | 817 条样本、单样本 2.03–5.09 秒、总分 40.5 |
| A/B 实验 | 单条用例多变体并行 | 6 条用例 × 2 变体，单次调用 1.1–2.4 秒，实验整体约 20 秒 |

### 4.2 安全

- 密码：RSA 公钥加密传输 + BCrypt 加盐哈希。
- 凭据：仓库凭据、模型 API Key 使用 AES-256-GCM 加密存储；外部 Agent 密钥只存哈希。
- 会话：HttpOnly + SameSite Cookie，前端不持有令牌。
- 授权：RBAC + `space_id` 强制校验；超管跨空间操作留审计。
- 执行：Runner 命令经安全校验，容器限制 CPU / 内存 / 网络。
- 输出：AI 输出护栏对 API Key、内部路径、IP 脱敏。

### 4.3 可靠性

- 状态短事务落库：Git / Docker / MinIO 不纳入数据库事务。
- 详情缓存三防：空值缓存 + 互斥锁 + TTL 抖动。
- 巡页任务兜底扫描（60 秒）与重启回收；A/B 实验启动时回收孤儿实验。
- 失败重试：克隆网络失败指数退避；调度事件自动与手动重试；巡页 LLM 仅对网络类失败重试。

### 4.4 可维护性

- Flyway 管理 37 个迁移脚本，版本连续无缺号；持久层只使用注解式 MyBatis。
- 一个模块一份 playbook，文档与实现同步维护。
- CI：后端 Maven 测试 + JaCoCo；前端 Vitest + 构建 + 依赖审计。

### 4.5 兼容性

- 测试对象限定为 Node.js / TypeScript / JavaScript 的 `@playwright/test` 项目。
- 浏览器目前仅完成 Chromium 实测，Firefox / WebKit 未验证。

---

## 5 数据需求

### 5.1 存储划分

| 存储 | 用途 |
|------|------|
| MySQL | 业务数据与会话，36 张表 |
| Redis | 详情缓存（穿透 / 击穿 / 雪崩三防）与分布式锁 |
| MinIO | 任务产物、巡页证据（截图 / 视频 / Trace） |
| Langfuse | Agent 与评测 Trace、观测明细、在线指标数据源 |

### 5.2 核心数据实体

| 领域 | 主要实体 |
|------|----------|
| 账号与空间 | `platform_user`、`user_session`、`space`、`space_member`、`space_join_request`、`platform_setting`、`platform_audit_log` |
| UI 自动化 | `test_repository`、`scene`、`task`、`task_artifact`、`schedule_event` |
| 巡页 | `patrol_scene`、`patrol_task`、`patrol_case`、`patrol_model_config`、`patrol_prompt_config` 等 |
| 评测 | `eval_prompt_version`、`eval_target`、`eval_dataset`、`eval_dataset_sample`、`eval_run`、`eval_run_case_result`、`eval_judge_budget`、`eval_online_policy` |
| A/B 实验 | `eval_ab_experiment`（实验配置与状态）、`eval_ab_run_result`（逐用例多变体结果）、`eval_ab_assignment`（在线分流预留） |

### 5.3 数据保留

- 巡页任务与全部证据保留 90 天。
- Langfuse Trace 保留 90 天，到期仅清理观测明细；平台评测结果与统计长期保留。

---

## 6 接口需求

### 6.1 风格

- 统一 `ApiResponse` 包装；业务异常映射为标准错误码与可读中文提示。
- 所有业务接口携带 `spaceId` 并校验归属；分页接口统一 `page / size / total`。

### 6.2 规模

26 个控制器、148 个 REST 接口。其中 A/B 实验接口 9 个：

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/api/evaluation/ab-experiments?spaceId` | 实验列表（含变体、评测集、结果条数） |
| GET | `/api/evaluation/ab-experiments/{id}?spaceId` | 实验详情 |
| POST | `/api/evaluation/ab-experiments` | 新建实验 |
| PUT | `/api/evaluation/ab-experiments/{id}?spaceId` | 编辑实验配置 |
| DELETE | `/api/evaluation/ab-experiments/{id}?spaceId` | 删除实验及结果 |
| POST | `/api/evaluation/ab-experiments/{id}/start?spaceId` | 启动 / 重跑 |
| POST | `/api/evaluation/ab-experiments/{id}/cancel?spaceId` | 终止 |
| GET | `/api/evaluation/ab-experiments/{id}/results?spaceId` | 逐用例多变体结果 |
| GET | `/api/evaluation/ab-experiments/{id}/analysis?spaceId` | 变体统计与显著性分析 |

### 6.3 对外开放接口

- Prompt Pull API：被测对象拉取 ACTIVE / 指定版本提示词。
- Langfuse Ingest 代理：外部 Agent 上报 Trace。

---

## 7 约束与假设

1. **只使用 Docker Runner**：不提供宿主机降级路径，宿主机必须可访问 Docker Socket。
2. **持久层只用注解式 MyBatis**：不使用 JPA，不使用 XML Mapper。
3. **评测引擎只通过 `TargetAdapter` 调用被测对象**：不得直接耦合具体 LLM / Agent 实现。
4. **A/B 实验采用配对设计**：同一用例跑所有变体，因此可做配对 t 检验；在线流量分流暂未接入。
5. **巡页与 A/B 依赖外部模型可用性**：模型不可用时巡页降级为规则判定，A/B 实验对应变体记为失败并计入统计。
6. **内置 Agent 不支持提示词版本注入**：A/B 实验中内置 Agent 只能做跨目标对比。

---

## 8 验收标准

| 模块 | 验收要点 |
|------|----------|
| 账号与空间 | 注册开关即时生效；昵称唯一且 ≤ 10 字符；跨空间访问被拒绝 |
| UI 自动化 | 任务可在容器内执行并归档产物；取消与重跑生效；网络失败自动重试 |
| 巡页 | 四类模型可独立选择；模型日志仅超管可见；孤儿任务可被回收；证据保留 90 天 |
| AI 助手 | 工具调用携带 `spaceId`；超 20 次模型调用熔断；Trace 可在在线监控查看 |
| Prompt 托管 | 同 `promptKey` 仅一个 ACTIVE；Pull API 权限校验生效 |
| 离线评测 | 空间 ≤ 3、目标 ≤ 2 并发；评分器可叠加；Judge 预算墙生效 |
| A/B 实验 | 可创建 / 启动 / 终止 / 重跑；提示词版本被强制注入；分析页给出 t 值、p 值、置信区间、效应量与结论；Trace 带实验标签 |
| 在线监控 | 可按时间范围聚合全部 Agent；指标含 P50 / P95、Token、评分分布 |
| 平台运维 | 用户管理与注册开关仅超管可见并可用 |
