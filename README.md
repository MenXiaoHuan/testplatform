# 易测（智能自动化测试平台）

[![Java CI with Maven](https://github.com/MenXiaoHuan/testplatform/actions/workflows/backend-ci.yml/badge.svg)](https://github.com/MenXiaoHuan/testplatform/actions/workflows/backend-ci.yml)
[![Node.js CI](https://github.com/MenXiaoHuan/testplatform/actions/workflows/frontend-ci.yml/badge.svg)](https://github.com/MenXiaoHuan/testplatform/actions/workflows/frontend-ci.yml)
[![Coverage](https://img.shields.io/badge/coverage-progress-informational)](https://github.com/MenXiaoHuan/testplatform/actions)
[![License](https://img.shields.io/badge/license-MIT-green.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-linux-docker-blue)](DEPLOYMENT.md)

---

## ✨ 功能特性

### 🔧 UI 自动化测试

- **仓库管理**：Git 地址仅允许 `https://` / `ssh://` / `git@host:path`，拒绝本机与内网地址，https 地址禁止内嵌用户名或 token；凭据支持公开 / HTTPS Token / SSH Deploy Key，AES-256-GCM 加密存储（加密密钥未配置时直接拒绝保存）；可配置安装命令、执行命令模板与测试根目录，默认结果索引 `test-results/.playwright-results.json`、产物目录 `.playwright-artifacts`；支持启用 / 停用与一键复制，删除会级联清理其下场景与任务数据
- **场景配置**：关联仓库（分支固定取仓库默认分支）+ 用例路径 / 目录 + 浏览器（chromium / firefox / webkit）+ 环境参数 JSON + 可视化定时（每天 / 每周多选 / 每月 / 自定义，自动生成 6 段 Cron）；调度线程每 60 秒扫描到期场景，租约 + 事件唯一键保证幂等，同一场景同时只允许一个执行中任务
- **Docker Runner**：短生命周期容器执行任务，隔离测试依赖，限制内存 2GB / 2 CPU / bridge 网络；clone 使用 `--depth 1 --single-branch`，网络抖动自动重试 3 次（指数退避），认证与分支错误立即失败
- **任务编排**：手动触发 · 定时触发 · 任务取消（协作式标记 + 轮询）· 重新执行；执行线程池核心 2 / 最大 4 / 队列 50，队列满直接失败并归因「系统繁忙」；同一场景重复触发会被拒绝
- **阶段与状态机**：阶段 `QUEUED → PREPARING → INSTALLING → TESTING → ARCHIVING → FINISHED`；状态 `QUEUED / RUNNING / SUCCESS / FAILED / TIMEOUT / CANCELED`（已提交取消但未结束时显示「取消中」）；安装超时 600s、测试超时 1800s；服务重启时把遗留 RUNNING 收敛为 FAILED / CANCELED，QUEUED 且未取消的任务自动重新派发
- **产物归档**：截图 / 视频 / Trace / 阶段日志自动上传 MinIO，单产物 100MB、单任务总量 1GB、测试日志 200MB 上限；下载走平台接口并校验空间成员身份；保留期默认不清理（可配置天数）
- **结果解析**：Playwright JSON reporter → 自动入库为结构化用例结果，支持按全部 / 失败 / 通过 / 跳过筛选，Trace 可经签名分享链接在 trace.playwright.dev 打开
- **巡页巡检**：入口页 + 补充入口（前置操作型 / 起始地址型）→ 前置解析 → LLM 规划用例 → 覆盖率补全 → 风险审批（允许写操作 / 允许破坏性操作）→ 用例执行 → 视觉判定；未授权的写 / 破坏性步骤由步骤守卫标记「已拦截」，未授权的同源变更请求由网络护栏阻断；时长预算 1~60 分钟（默认 20），模型环节异常时标记降级并退回 DOM / 控制台规则；并发 10、排队 100，证据保留 90 天
- **巡页模型与提示词**：OpenAI 兼容模型接入（Base URL / API Key 加密 / 视觉 · 工具调用 · JSON 输出能力 / temperature），解析 / 规划 / 补全 / 判定四类模型独立选择（解析与补全可留空回退规划）；「提示词」页签仅超级管理员可见，可按四类分别覆盖系统提示词并一键恢复内置默认；模型调用最多 2 次尝试（仅网络类失败重试），图片长边压缩至 1568
- **巡页任务详情**：按 Run 分组（主入口 + 补充入口）的用例录屏、步骤截图、控制台与 DOM 证据；统计卡片（用例通过 / 元素覆盖 / 失败用例 / LLM Token / 保留至）、失败与降级时的解决建议、模型快照；模型日志（规划 / 覆盖率 / 前置解析 / 判定的原始上下文与输出，仅超级管理员可见）

### 🤖 知知（AI 智能助手）

- **ReAct 循环推理**：Spring AI Alibaba Agent · 思考 → 调用工具 → 观察 → 回答，单次会话最多 20 次模型调用熔断
- **结构化输出**：sections-only（heading / paragraph / list / code / quote / table 六种块）· 省 40-50% Token
- **内置工具集**：TaskTool / SceneTool / RepositoryTool / LogPreprocessingTool / LoadSkillContentTool / LoadSkillDocumentTool（6 个工具、8 个方法，均为只读查询与日志分析）
- **Skills 按需加载**：启动时只扫 frontmatter 生成索引（business-knowledge / error-analysis），LLM 判断需要时才加载正文或子文档
- **上下文压缩**：预估 Token 超过上限 8000 的 80% 或消息数超过 50 时触发，保留最近 3 条原文并摘要更早消息（优先 LLM 摘要，30s 超时回退规则摘要）；仍超上限改为激进压缩
- **额度与输入安全**：单用户每日 50 次（Redis 按用户 + 自然日计数，Redis 异常时放行）· 全局并发 4（排队最多 5 秒）· 单次输入上限 10000 字符，命中越狱 / 指令覆盖等模式直接拦截
- **全链路 Trace**：对话阶段与模型 / 工具调用 Observation 异步写入 Langfuse（队列上限 2000，满则静默丢弃；URL 凭据与 token 自动脱敏）· 支持上游 `traceparent` 继承并回写 `X-Trace-Id` · 在「模型评测 → 在线监控」统一查看
- **故障排查**：「帮我分析任务 123 为什么失败了」→ 自动调 TaskTool + LogPreprocessingTool → 输出结构化故障详情
- **SSE 流式**：meta / chunk / complete / error 四类事件 · 打字机效果 + fade-in 动画 · 会话缓存 30 分钟

### 📊 大模型评测

- **Prompt 托管中心**：版本状态 `DRAFT / ACTIVE / DEPRECATED` 可任意互转，同一 `promptKey` 同一时间只允许一个 `ACTIVE`（激活新版自动废弃旧版）；类型分系统 / 评审 / 抽取 / 自定义；Agent 通过 Pull API 拉取当前 ACTIVE 版本（ETag + Caffeine 缓存，命中返回 304）
- **通用被评目标**：LLM API · HTTP Agent · 平台内置 Agent，适配器模式统一接口；内置 Agent 仅超级管理员可见与操作；外部 Agent 未配置离线 Endpoint 时只能参与在线评测，其 Endpoint 走 SSRF 校验；支持单样本超时（默认 120s）、失败重试（默认 2 次）、标签与在线 Trace 密钥（可轮换，轮换后旧密钥立即失效）
- **评测集**：内置 6 个只读基线（GSM8K / MMLU / HumanEval / C-Eval / TruthfulQA / MBPP），每集预置 100 条示例样本，官方全集每天 03:00 自动同步（失败下次启动重试）；JSONL 导入（必填 `input`，可选 `golden_answer` / `keywords` / `reference_context` / `metadata`，单文件 50MB，导入会先清空该评测集现有样本）；支持评测集级「推荐评估器」，启动离线评测时自动带入
- **离线评测**：固定评测集批量跑批 · 状态 `PENDING / RUNNING / COMPLETED / FAILED / CANCELLED` · 支持终止与重跑（重跑覆盖原运行并清除上次样本结果）· 并发数 1~16（默认 2）· 空间级护栏 3 条 + per-Target 护栏 2 条 · 相同配置 60 秒内幂等拦截
- **评分器**：规则匹配（含关键词）/ 精确匹配 / JSON Schema / LLM-as-Judge / Trace 断言 / Trace 快照，按权重加权；未配置评分器时只记录输出、不产生评分
- **Judge 预算护栏**：全局日预算（默认 500 万）+ 策略分钟级限流（60 次/分）双层；超限或 LLM 调用失败自动降级为规则匹配
- **在线评测**：Langfuse 自动采集真实生产请求 → 按策略扫描（间隔默认 5 分钟、回看默认 24 小时、单次上限 20、扫描抖动 ±20%）→ 自动评分并回写 Langfuse `online_weighted` · 评分留痕存 `eval_online_scoring`（策略 + Trace 唯一，已评过自动跳过）· 低分 Trace 标记 `low_score`
- **在线监控**：Trace 浏览器支持按类别筛选（在线 / 离线 / 内部 Agent，内部 Agent 仅超级管理员可见）· 聚合延迟 P50 / P95 / P99、Token 输入输出、请求数与自动评分分布 · Trace 保留 90 天（每天 02:30 清理）
- **A/B 实验**：1 个对照组 + 最多 4 个实验组 · 配对设计（用例串行推进、单条用例内各变体并行，并行度 6）· 单空间同时最多 2 条实验 · 提示词版本强制注入（LLM API 用模板消息；HTTP Agent 注入 `{{system_prompt}}` 与 `X-Eval-Prompt-Key` / `X-Eval-Prompt-Version` / `X-Eval-Prompt-Override` 头；内置 Agent 拒绝注入）· 配对 t 检验（t 值 / p 值 / 95% 置信区间 / 效应量 dz，α = 0.05，配对样本 < 2 条不检验）· 状态 `DRAFT / RUNNING / PAUSED / COMPLETED / FAILED`，支持终止与重跑，服务重启时把遗留 RUNNING 回收为 PAUSED · Trace 打上 `ab_experiment_id` / `ab_group` / `ab_variant` / `prompt_version_id` 等标签

### 🏗️ 平台基础设施

- **RBAC 三角色**：Space 内 ADMIN / OPERATOR / VIEWER；平台级超级管理员可跨空间进入、编辑与删除（视为该空间 ADMIN）
- **多租户隔离**：所有业务数据通过 `space_id` 关联，后端强制校验
- **审批流程**：自助注册（开关持久化在 `platform_setting.registration_enabled`，超管可在界面即时开关）→ 设置昵称时自动创建个人空间 → 申请加入 → Space ADMIN 审批
- **账号安全**：密码 RSA 公钥加密传输 + BCrypt 加盐哈希 · 昵称全平台唯一（≤ 10 字符）· 头像 PNG / JPG / WEBP ≤ 2MB · 会话 Cookie `HttpOnly`（存 `user_session`，14 天滑动过期）
- **凭据加密**：仓库私有凭据 AES-256-GCM 加密存储，接口不回传明文
- **平台运维**：超管专属用户管理（查看 / 编辑 / 重置密码（会清空该用户全部会话）/ 删除），注册开关即时生效
- **审计日志**：超管用户管理、注册开关、调度事件管理等操作落库可追溯
- **详情缓存三防**：空值占位防穿透 · Redis 分布式锁 + 进程内对象锁防击穿 · TTL 抖动防雪崩

---

## 🏗️ 系统架构

```mermaid
flowchart TD
    User[用户浏览器] --> Web[Vue 3 + Nginx]
    Web -->|api| Server[Spring Boot Server]
    Web -->|SSE chat stream| Server
    Server -->|MyBatis| MySQL[MySQL]
    Server -->|RedisTemplate| Redis[Redis]
    Server -->|MinIO SDK| MinIO[MinIO]
    Server -->|Docker Socket| Runner[Docker Runner]
    Runner --> Repo[测试仓库 Playwright test]
    Server -->|巡页快照 / 用例执行| Runner
    Runner --> Target[巡页目标页面 URL]
    Server -->|巡页规划 / 判定| PatrolLLM[巡页模型 API]

    subgraph Agent[AI Agent ReAct]
        Server -->|SystemPromptHook| Prompt[AGENT.md + Skills Index]
        Server -->|ReactAgent| LLM[LLM API deepseek-chat]
        LLM -->|Tool Call| Tools[TaskTool SceneTool LogPreprocessingTool]
        Tools --> Redis
        Server -->|AgentTraceRecorder| Langfuse
    end

    subgraph Eval[大模型评测]
        Server -->|TargetAdapter| EvalTarget[LLM API / HTTP Agent / Builtin]
        Server -->|Langfuse SDK| Langfuse[Langfuse]
        EvalTarget -->|Prompt API| Server
    end
```

### 核心设计决策

| 决策 | 原因 |
|------|------|
| **Docker Runner only**（无宿主机降级路径）| 隔离测试执行环境 · 避免依赖污染 · 支持资源限制 |
| **短事务状态落库**（不包大事务）| Git / Docker / MinIO 都不是数据库事务能回滚的资源 |
| **详情缓存三防**（穿透 / 击穿 / 雪崩）| 空值缓存 + 互斥锁 + TTL 抖动 |
| **Flyway + MyBatis 注解 Mapper**（不用 JPA）| SQL 可控 · 任务状态和分页查询更透明 · 纯注解避免 XML 分散 |
| **sections-only 输出**（不派 response）| LLM 只输出结构化 JSON，后端派生纯文本 · 省 40-50% Token · 避免双写不一致 |
| **Agent Trace 存 Langfuse**（统一在线监控查看）| 无需自建存储 · 与评测 Trace 同源 · 平台按 90 天保留策略每天 02:30 定时清理 |
| **Prompt 托管中心 API 拉取**（不硬编码）| 版本可回滚 · Langfuse Trace 自动关联 Prompt 版本 · A/B 实验强制注入 |
| **巡页预算 + 降级**（不追求一次跑完）| 时长预算（1~60 分钟，默认 20）+ 风险审批；模型环节异常时标记降级并退回 DOM/控制台规则，避免阻断巡检 |

---

## 🚀 快速开始

### 前置要求

| 组件 | 版本 |
|------|------|
| Docker Engine | ≥ 25.0 |
| Docker Compose Plugin | ≥ 2.20 |
| Git | 任意 |

### 5 步启动本地开发环境

```bash
# 1. 克隆代码
git clone https://github.com/MenXiaoHuan/testplatform.git
cd testplatform

# 2. 创建 .env（替换所有 <...> 占位值）
cp .env.example .env
# 编辑 .env，最少要填：PLATFORM_DB_PASSWORD / PLATFORM_REDIS_PASSWORD /
#                      PLATFORM_MINIO_SECRET_KEY / PLATFORM_DEEPSEEK_API_KEY /
#                      PLATFORM_CREDENTIAL_KEY（openssl rand -base64 32）
# 如需「模型评测 → 在线监控」，还要补齐 LANGFUSE_* 变量
# （LANGFUSE_SALT / LANGFUSE_ENCRYPTION_KEY / LANGFUSE_PUBLIC_KEY 等，清单与示例见
#   DEPLOYMENT.md 4.5；本地 compose 会强制校验这些变量，缺失时无法启动）

# 3. 启动所有服务（MySQL + Redis + MinIO + Langfuse + Server + Web）
docker compose up -d --build

# 4. 等健康检查通过（首次启动含镜像拉取与 Flyway 迁移，通常 1~3 分钟）
docker compose ps

# 5. 打开浏览器
#    前端：http://localhost:5173
#    后端：http://localhost:8080/api/auth/public-key
```

### 生产部署

```bash
# 完整单机 / 分机 / K8s / 云托管部署指南见 DEPLOYMENT.md
docker compose -f docker-compose.prod.yml up -d --build
```

### 首次创建超级管理员

全新环境没有账号时，注册入口默认关闭，需要按下面顺序初始化：

```bash
# 1) 临时开启注册（该环境变量只是「数据库无记录时」的默认值）
sed -i 's/^PLATFORM_REGISTRATION_ENABLED=.*/PLATFORM_REGISTRATION_ENABLED=true/' .env
docker compose -f docker-compose.prod.yml up -d --force-recreate server

# 2) 浏览器 → http://localhost:5173 → 注册并设置昵称

# 3) 把该账号升级为超级管理员（也可以预先创建 username=admin 的账号，
#    Flyway V18 会自动把已存在的 admin 升级为超管）
docker compose -f docker-compose.prod.yml exec mysql \
  mysql -uroot -p"$PLATFORM_DB_PASSWORD" "$PLATFORM_DB_NAME" \
  -e "UPDATE platform_user SET is_super_admin = 1 WHERE username = '<你的用户名>';"

# 4) 用超管登录 → 平台运维 → 用户管理 → 关闭「允许自助注册」
#    关闭后写入 platform_setting，重启服务不会回退
```

> 注册开关已从配置文件迁移到数据库（`platform_setting.registration_enabled`），日常启停直接在界面操作，无需重启服务。

---

## 📚 文档

| 文档 | 内容 |
|------|------|
| [docs/README.md](docs/README.md) | 文档导航与维护约定 |
| [docs/requirements.md](docs/requirements.md) | 项目总体需求文档：业务目标、角色权限、功能 / 非功能需求、数据与接口、验收标准 |
| [docs/prototype-design.md](docs/prototype-design.md) | 原型图设计文档：全局规范、页面关系总览、26 个页面原型（界面关系图 + 真实截图）、关键交互流程 |
| [docs/code-style.md](docs/code-style.md) | 前后端代码编写规范、Git 提交规范、AI 协作与完成定义 |
| [docs/playbooks/](docs/playbooks/) | 各模块业务 playbook：业务场景、功能操作、规则限制、故障排查 |
| [DEPLOYMENT.md](DEPLOYMENT.md) | 本地开发、单机 / 分机 / K8s / 云托管部署、监控、备份与安全加固 |

模块 playbook 与代码模块一一对应：

| 模块 | Playbook |
|------|----------|
| 账号与空间 | [01-account-and-space.md](docs/playbooks/01-account-and-space.md) |
| UI 自动化 - 仓库 | [02-repository.md](docs/playbooks/02-repository.md) |
| UI 自动化 - 场景 | [03-scene.md](docs/playbooks/03-scene.md) |
| UI 自动化 - 任务 | [04-task.md](docs/playbooks/04-task.md) |
| UI 自动化 - 巡页 | [12-patrol.md](docs/playbooks/12-patrol.md) |
| AI 智能助手 | [05-ai-assistant.md](docs/playbooks/05-ai-assistant.md) |
| 评测 - Prompt 托管 | [06-prompt.md](docs/playbooks/06-prompt.md) |
| 评测 - 被评目标 | [07-target.md](docs/playbooks/07-target.md) |
| 评测 - 评测集 | [08-dataset.md](docs/playbooks/08-dataset.md) |
| 评测 - 离线评测 | [09-offline-evaluation.md](docs/playbooks/09-offline-evaluation.md) |
| 评测 - A/B 实验 | [13-ab-experiment.md](docs/playbooks/13-ab-experiment.md) |
| 评测 - 在线监控 | [10-online-monitoring.md](docs/playbooks/10-online-monitoring.md) |
| 平台运维 - 用户管理 | [11-platform-admin.md](docs/playbooks/11-platform-admin.md) |

---

## 🛠️ 技术栈

| 分层 | 技术 |
|------|------|
| **前端** | Vue 3 · TypeScript · Vite · Pinia · Element Plus · Axios · marked + DOMPurify · highlight.js · Vitest |
| **后端** | Spring Boot 3.5 · Spring Web · MyBatis（注解式）· Flyway · Spring Data Redis |
| **AI Agent** | Spring AI Alibaba Agent 1.1.2 · ReAct 模式 · SSE 流式 |
| **存储** | MySQL 8 · Redis 7 · MinIO（对象存储）|
| **执行** | Docker Runner · Playwright Runner 镜像（`mcr.microsoft.com/playwright`）|
| **工程化** | Docker · Docker Compose · GitHub Actions · JaCoCo |
| **评测** | Langfuse（LLM 可观测 + 评测平台）· DuckDB（评测结果分析）|

> ⚠️ 后端持久层**只使用注解式 MyBatis**，不使用 JPA，不使用 XML Mapper。

---

## 📁 项目结构

```
testplatform/
├── test-platform-server/       # Spring Boot 后端
│   ├── src/main/java/.../platform/
│   │   ├── ai/                       # AI Agent 模块
│   │   │   ├── config/               # ReactAgent / DeepSeek / SystemPrompt 配置
│   │   │   ├── controller/           # AgentController（chat / chatStream）
│   │   │   ├── service/              # AgentService（对话主入口）
│   │   │   ├── tools/                # 内置 Tool
│   │   │   ├── hook/                 # SystemPromptHook
│   │   │   ├── skill/                # SkillIndexLoader（按需加载）
│   │   │   ├── session/              # ChatSessionManager（Caffeine + 30min TTL）
│   │   │   ├── output/               # OutputFormatFallbackService（四层兜底）
│   │   │   ├── ModelCallTraceAspect  # AOP 拦截 ChatModel.call()
│   │   │   └── ToolTraceAspect       # AOP 拦截 @Tool 方法
│   │   ├── evaluation/                # 大模型评测（Prompt / 目标 / 评测集 / 离线 / A-B / 在线）
│   │   │   ├── prompt/                 # Prompt 托管与 Pull API
│   │   │   ├── target/                 # 被评目标与 TargetAdapter
│   │   │   ├── dataset/                # 评测集与用例
│   │   │   ├── offline/                # 离线评测编排、评分器、并发护栏
│   │   │   ├── abtest/                 # A/B 实验（配置 / 编排 / 配对 t 检验 / 接口）
│   │   │   └── online/                 # 在线策略与监控聚合
│   │   ├── admin/                     # 平台运维（超管用户管理 / 注册开关）
│   │   ├── task/                      # 任务模块（核心）
│   │   ├── patrol/                    # 巡页（场景 / 任务 / 规划 / 判定 / 模型配置 / 调度 / 保留）
│   │   ├── runner/                    # Docker Runner 执行器
│   │   ├── scene/                     # 场景 + 定时调度（租约机制）
│   │   ├── repository/                # 仓库 + 私有凭据加密
│   │   ├── space/                     # Space + RBAC + 审批
│   │   ├── auth/                      # 登录注册 + 会话
│   │   ├── storage/                   # MinIO 对象存储
│   │   ├── cache/                     # Redis 详情缓存（穿透/击穿/雪崩三防）
│   │   ├── common/                    # ApiResponse / 异常处理 / 凭据加密
│   │   └── audit/                     # 审计日志
│   └── src/main/resources/
│       ├── AGENT.md                   # Agent 系统提示词
│       ├── application.yml
│       ├── Dockerfile / Dockerfile.dev
│       ├── pom.xml
│       ├── patrol/patrol.js           # 巡页执行脚本（入口/补充状态快照 / 前置执行 / 用例执行 / 证据采集）
│       └── db/migration/              # Flyway 迁移（V1~V37）
│
├── test-platform-web/          # Vue 3 前端
│   ├── src/
│   │   ├── views/                     # 页面
│   │   │   ├── auth/                  # 登录 / 注册
│   │   │   ├── repository/            # 仓库管理
│   │   │   ├── scene/                 # 场景管理
│   │   │   ├── task/                  # 任务列表 / 详情
│   │   │   ├── patrol/                # 巡页列表 / 任务抽屉 / 模型配置
│   │   │   ├── evaluation/            # Agent / Prompt / 评测集 / 离线任务 / A/B 实验 / 在线监控
│   │   │   └── space/                 # 空间审批
│   │   ├── components/ai/             # AiAssistantDialog（AI 对话框）
│   │   ├── stores/                    # Pinia Store（auth · space · task · ai）
│   │   ├── api/                       # API 封装（Axios + 统一响应解包）
│   │   ├── types/                     # DTO 类型定义
│   │   └── utils/                     # 工具函数（artifact / stage-log / task-display / space-permissions）
│   ├── Dockerfile / Dockerfile.dev
│   ├── vite.config.ts
│   └── package.json
│
├── docker-compose.yml                 # 本地开发编排
├── docker-compose.prod.yml            # 单机生产编排
├── .env.example                       # 环境变量模板
├── .github/workflows/                 # CI
│   ├── backend-ci.yml                 # Maven test + JaCoCo
│   └── frontend-ci.yml                # npm test --coverage + build + audit
└── docs/
    ├── README.md                        # 文档导航（模块 playbook 索引）
    ├── requirements.md                  # 项目总体需求文档
    ├── prototype-design.md              # 原型图设计文档（页面原型 + 真实截图）
    ├── code-style.md                    # 前后端代码编写规范（人与 AI 共用）
    ├── images/screenshots/              # 26 张页面截图（由原型图设计文档索引）
    └── playbooks/                       # 一个模块一份业务 playbook
        ├── 01-account-and-space.md      # 账号 / 空间 / 角色 / 审批
        ├── 02-repository.md             # 仓库接入与私有凭据
        ├── 03-scene.md                  # 场景配置与定时调度
        ├── 04-task.md                   # 任务执行 / 日志 / 产物
        ├── 05-ai-assistant.md           # AI 智能助手
        ├── 06-prompt.md                 # Prompt 托管
        ├── 07-target.md                 # 被评目标 / 外部 Agent 接入
        ├── 08-dataset.md                # 评测集
        ├── 09-offline-evaluation.md     # 离线评测
        ├── 10-online-monitoring.md      # 在线监控与策略
        ├── 11-platform-admin.md         # 用户管理与注册开关
        ├── 12-patrol.md                 # 巡页巡检 / 模型配置 / 审批 / 证据
        └── 13-ab-experiment.md          # A/B 实验 / 强制注入 / 配对 t 检验
```

---

# 🧪 测试

```bash
# 后端（Maven + JaCoCo）
cd test-platform-server
mvn test

# 前端（Vitest + Coverage）
cd test-platform-web
npm ci
npm test -- --coverage
npm run build

# CI 自动在每次 push / PR 时执行
# 见 .github/workflows/
```

---

## 🧭 路线图（Roadmap）

| 阶段 | 能力 | 状态 |
|------|------|------|
| **已完成** | UI 自动化测试（仓库 / 场景 / 任务 / Docker Runner / 产物归档）| ✅ |
| **已完成** | 巡页巡检（入口/补充入口快照 / 前置解析 / LLM 规划 / 覆盖率补全 / 风险审批 / 视觉判定 / 模型日志）| ✅ |
| **已完成** | AI 智能助手（ReAct / Tools / Skills / Trace / SSE）| ✅ |
| **已完成** | 平台基础（登录 / 权限 / Space / 审批）| ✅ |
| **已完成** | 大模型评测（Prompt 托管 / 目标接入 / 评测集 / 离线评测 / A/B 实验 / 在线监控已可用；全量评分能力持续完善）| ✅ |
| **规划中** | 性能测试 | 📋 |
| **规划中** | 接口自动化 | 📋 |
| **规划中** | K8s 多实例 + Runner 远程 DinD 调度 | 📋 |
| **规划中** | Grafana + Prometheus 监控大盘上线 | 📋 |

---

## 🤝 贡献指南

欢迎 Issue 和 Pull Request！

1. Fork 本仓库
2. 从 `main` 创建 feature 分支（`git checkout -b feature/my-feature`）
3. 阅读 [代码编写规范](docs/code-style.md)，按规范修改并补充测试
4. 提交变更（`git commit -m 'feat: add my feature'`）
5. 推送到 Fork（`git push origin feature/my-feature`）
6. 提交 Pull Request

### 提交规范

| 前缀 | 用途 |
|------|------|
| `feat:` | 新功能 |
| `fix:` | Bug 修复 |
| `docs:` | 文档变更 |
| `refactor:` | 重构（不改行为）|
| `test:` | 测试相关 |
| `chore:` | 构建 / 工具变更 |

---

## 📄 License

[MIT License](LICENSE)

---

## 📝 项目信息

| 项 | 内容 |
|----|------|
| 仓库 | https://github.com/MenXiaoHuan/testplatform |
| 技术栈 | Vue 3 + Spring Boot 3.5 + Docker + Langfuse |
| Runner | **只使用 Docker Runner**（无宿主机降级路径）|
| 测试范围 | Node.js / TypeScript / JavaScript `@playwright/test` 项目 |
| 状态 | 🟢 活跃开发 |
