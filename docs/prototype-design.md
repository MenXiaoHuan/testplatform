# 易测（智能自动化测试平台）原型图设计文档

| 项 | 内容 |
|----|------|
| 文档版本 | v1.0 |
| 截图环境 | 本地 `docker compose` 全量环境，前端 `http://localhost:5173`，视口 1707×1067 |
| 截图时间 | 2026-12-29 |
| 截图目录 | [`docs/images/screenshots/`](images/screenshots/)（26 张，均为真实页面截图） |
| 配套文档 | [总体需求文档](requirements.md)、[模块 playbook](playbooks/)、[代码规范](code-style.md) |

> 截图账号为本地演示账号（超级管理员，所在空间「徐子豪的测试空间」），页面中的仓库、场景、任务、巡页、评测数据均为该空间的真实业务数据；A/B 实验相关截图来自该模块的实测运行（6 条用例 × 2 个变体）。

---

## 1 设计目标与原则

1. **一屏一任务**：列表页只承载「浏览 + 发起操作」，详情与配置放进抽屉 / 弹窗，避免页面跳转打断心流。
2. **状态可见**：任何异步过程（任务、巡页、离线评测、A/B 实验）都能在列表看到状态，并在详情中看到进度与阶段。
3. **证据可追**：每个结果行都提供「查看 Trace / 查看链路」入口，从业务结果直达 Langfuse 观测明细。
4. **配置收口**：同类配置集中在同一入口（如巡页的「模型配置」抽屉内含「模型 / 提示词」两个页签）。
5. **统一语言**：界面文案与文档统一使用中文术语（空间、场景、任务、巡页、Agent、Prompt、评测集、离线任务、A/B 实验、在线监控）。

---

## 2 全局设计规范

### 2.1 布局框架

```
┌──────────────┬───────────────────────────────────────────────┐
│ 当前空间下拉  │                                               │
│ 广场          │                主内容区                        │
│ ─────────    │   卡片容器（标题 + 工具按钮 + 表格 + 分页）      │
│ UI 自动化 ▾   │                                               │
│ 模型评测 ▾   │                                               │
│ 平台运维 ▾   │                                               │
│ ─────────    │                                               │
│ 用户头像/菜单 │                              知知（悬浮助手）  │
└──────────────┴───────────────────────────────────────────────┘
```

- 左侧固定导航（宽度约 250px），顶部为空间切换与「广场」入口，中部为三个可折叠菜单分组，底部为当前用户与「菜单」。
- 主内容区为白色圆角卡片，页面内边距 24px，最大宽度 1240px。
- 右下角固定「知知」AI 助手悬浮入口。

### 2.2 导航结构

| 分组 | 菜单项 | 路由 |
|------|--------|------|
| UI 自动化 | 仓库管理 / 场景管理 / 巡页 | `/spaces/{id}/repos`、`/scenes`、`/patrol` |
| 模型评测 | Agent 管理 / Prompt 管理 / 评测集管理 / 离线任务 / **A/B 实验** / 在线监控 | `/evaluation/targets`、`/prompts`、`/datasets`、`/runs`、`/ab-tests`、`/monitor` |
| 平台运维 | 空间审批（ADMIN）/ 用户管理（超管） | `/access-requests`、`/users` |

当前路由所在分组自动展开；无权限的菜单项不渲染。

### 2.3 视觉规范

- 主色：青绿色（`#0f766e` 一类）用于主按钮、选中菜单、链接按钮；语义色沿用 Element Plus（success / warning / danger / info）。
- 卡片：白底、1px 浅灰描边、圆角 10–12px，列表页统一使用 `ListPageShell`。
- 字号：页面标题 14px 加粗；表格正文 13–14px；辅助说明 12px 灰色（`#94a3b8`）。
- 图标：菜单项以文字为主，状态用标签表达，不堆叠装饰性图标。

### 2.4 表格规范

- 列内容超出宽度统一 **省略号截断 + 鼠标悬停显示完整内容**（`CellTooltip` 组件）。
- 关键列固定宽度（序号、状态、耗时、操作），文本列使用 `min-width` 自适应。
- 操作列使用文字链接按钮，主操作（分析 / 启动）在前，危险操作（删除）在后并用红色。
- 列表默认分页 10 条 / 页，底部显示 `Total N` 与页码。
- 表格为空时给出可执行的空态文案（例如「暂无 A/B 实验，点击右上角『新建实验』」）。

### 2.5 弹窗与抽屉规范

- 新建 / 编辑类弹窗统一使用 `app-form-dialog` 样式：宽 920px、顶部 4vh、**单页内容滚动**，按「基础信息 → 业务配置 → 高级配置」分区，每区有标题与一句说明。
- 表单使用 12 栅格（`app-span-4/6/12`），必填项在标签后标注。
- 详情类使用右侧抽屉（宽度 50%–76%），内部用页签拆分「概览 / 明细 / 日志」。
- 破坏性操作（删除、重跑、终止）必须二次确认，确认文案说明影响范围。

### 2.6 状态与反馈

- 状态标签：草稿（info）、运行中（warning）、已完成（success）、失败（danger）、已暂停（info）。
- 异步任务：列表在存在运行中任务时自动轮询（4 秒），全部结束后自动停止，并在标题右侧提示「状态自动更新中…」。
- 操作结果通过右上角 Toast 反馈；失败时展示后端返回的可读原因。

### 2.7 页面关系总览

平台采用「**列表页 → 详情（抽屉 / 页面）→ 证据（Trace / 日志）**」的三层结构：列表页只做浏览与发起操作，详情承载过程与结论，证据层提供可追溯的原始数据。跨页面的数据引用关系为：**仓库 → 场景 → 任务**，以及 **Agent / Prompt / 评测集 → 离线任务与 A/B 实验**。

```mermaid
flowchart TD
    Login["登录 / 注册"] --> Plaza["空间广场"]
    Plaza -->|"进入空间"| Shell["空间主框架<br/>左侧导航 + 知知悬浮入口"]

    Shell --> UI["UI 自动化"]
    Shell --> EV["模型评测"]
    Shell --> OP["平台运维"]

    UI --> Repo["仓库管理"]
    UI --> Scene["场景管理"]
    UI --> Patrol["巡页列表"]
    Repo -->|"新增 / 编辑"| RepoDlg["仓库弹窗"]
    Scene -->|"新增 / 编辑"| SceneDlg["场景弹窗"]
    Scene -->|"查看任务"| TaskList["任务列表"]
    TaskList -->|"详情"| TaskDetail["任务详情"]
    TaskDetail -->|"AI 分析"| Assistant["知知对话框"]
    Patrol -->|"模型配置"| ModelCfg["模型 / 提示词配置抽屉"]
    Patrol -->|"历史"| PatrolHistory["执行历史抽屉"]
    PatrolHistory -->|"详情"| PatrolDetail["巡页任务详情抽屉"]

    EV --> Target["Agent 管理"]
    EV --> Prompt["Prompt 管理"]
    EV --> Dataset["评测集管理"]
    EV --> Run["离线任务列表"]
    EV --> AB["A/B 实验列表"]
    EV --> Monitor["在线监控"]
    Run -->|"启动评测"| RunDlg["启动评测弹窗"]
    Run -->|"结果"| RunDrawer["离线结果抽屉"]
    AB -->|"新建 / 编辑"| ABDlg["实验配置弹窗"]
    AB -->|"分析"| ABAnalysis["分析抽屉 · 显著性分析"]
    ABAnalysis -->|"切换页签"| ABResults["样本结果"]
    ABResults -->|"查看 Trace"| TraceDrawer["Trace 详情抽屉"]
    RunDrawer -->|"查看 Trace"| TraceDrawer
    Monitor -->|"查看链路"| TraceDrawer

    OP --> Approval["空间审批"]
    OP --> Users["用户管理"]
```

页面级上下游与浮层关系：

| 页面 | 上游入口 | 下游跳转 | 浮层 / 抽屉 |
|------|----------|----------|-------------|
| 登录 / 注册 | 直接访问 | 空间广场（登录成功） | 注册切换 |
| 空间广场 | 登录成功、侧栏「广场」 | 空间主框架（行内「进入」） | 创建 / 编辑空间弹窗 |
| 仓库管理 | 侧栏 UI 自动化 | —（被场景引用） | 新增 / 编辑仓库弹窗 |
| 场景管理 | 侧栏 UI 自动化 | 任务列表（「查看任务」） | 新增 / 编辑场景弹窗 |
| 任务列表 | 场景管理 | 任务详情（「详情」） | — |
| 任务详情 | 任务列表 | 知知对话框（「AI 分析」） | 运行过程、完整日志、产物下载 |
| 巡页列表 | 侧栏 UI 自动化 | 执行历史抽屉（「历史」） | 模型 / 提示词配置抽屉、新建巡页弹窗 |
| 巡页执行历史 | 巡页列表 | 巡页任务详情抽屉（「详情」） | — |
| 巡页任务详情 | 执行历史 | — | 概览 / 用例 / 模型日志页签 |
| Agent 管理 | 侧栏 模型评测 | —（被离线任务、A/B 实验引用） | 新增 / 编辑 Agent 弹窗 |
| Prompt 管理 | 侧栏 模型评测 | —（被 A/B 实验强制注入引用） | 版本查看 / 编辑弹窗 |
| 评测集管理 | 侧栏 模型评测 | —（被离线任务、A/B 实验引用） | 新增用例 / JSONL 导入弹窗 |
| 离线任务列表 | 侧栏 模型评测 | 离线结果抽屉（「结果」） | 启动评测弹窗 |
| 离线任务结果 | 离线任务列表 | Trace 详情抽屉 | — |
| A/B 实验列表 | 侧栏 模型评测 | 分析抽屉（「分析」） | 新建 / 编辑实验弹窗 |
| A/B 显著性分析 | 实验列表 | 样本结果（同抽屉页签） | — |
| A/B 样本结果 | 分析抽屉 | Trace 详情抽屉（「查看 Trace」） | — |
| 在线监控 | 侧栏 模型评测 | Trace 详情抽屉（「查看链路」） | 在线策略配置 |
| 空间审批 | 侧栏 平台运维 | — | — |
| 用户管理 | 侧栏 平台运维 | — | 查看 / 编辑用户弹窗 |
| 知知对话框 | 右下角悬浮入口、任务详情「AI 分析」 | — | — |

第 3 章每个模块小节另附一张**本模块界面关系图**，与上表互补：总览图看全局结构，单模块图看本页的入口与去向。

---

## 3 页面原型

### 3.1 登录 / 注册

- **定位**：平台入口，承载登录与自助注册。
- **布局**：左栏品牌区（大标题「让每一次调用 都可评测、可追踪」+ 四条能力卖点：接入与追踪、Prompt 管理、评测闭环、UI 自动化执行）；右栏登录卡片。
- **元素**：用户名、密码、登录按钮、「立即注册」入口。
- **交互**：密码经 RSA 公钥加密后提交；注册受平台注册开关控制，关闭时不可注册。

**界面关系**

```mermaid
flowchart LR
    A["直接访问 /login"] --> B["登录 / 注册"]
    B -->|"登录成功"| C["空间广场"]
    B -->|"首次注册"| D["设置昵称 + 创建默认空间"]
    D --> C
```

![登录页](images/screenshots/01-login.jpg)

### 3.2 空间广场

- **定位**：登录后的落地页，用于选择 / 管理空间。
- **元素**：问候语、「创建空间」按钮、空间表格（空间名称 / Owner / 空间说明 / 操作：进入、编辑、删除）。
- **规则**：普通用户只访问自己所属空间；超级管理员可访问并操作全部空间。

**界面关系**

```mermaid
flowchart LR
    A["登录成功"] --> B["空间广场"]
    C["侧栏 · 广场"] --> B
    B -->|"进入"| D["空间主框架"]
    B -->|"创建 / 编辑"| E["空间弹窗"]
```

![空间广场](images/screenshots/02-space-plaza.jpg)

### 3.3 仓库管理

- **定位**：接入被测仓库并配置执行命令。
- **元素**：「新增仓库」按钮；表格列：启用开关、仓库名称、Git 地址、访问方式（公有 / HTTPS Token / SSH Deploy Key）、默认分支、操作（编辑 / 复制 / 删除）。
- **交互**：私有凭据加密存储，编辑时不回显明文。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · UI 自动化"] --> B["仓库管理"]
    B -->|"新增 / 编辑 / 复制"| C["仓库弹窗"]
    B -.被引用.-> D["场景管理"]
```

![仓库管理](images/screenshots/03-repository.jpg)

### 3.4 场景管理

- **定位**：把仓库 + 分支 + 浏览器 + 选择器 + 定时组合成可执行场景。
- **元素**：「新增场景」按钮；表格列：任务列表（查看任务）、场景名称、所属仓库、执行模式、最近执行、操作（编辑 / 复制 / 删除）。
- **交互**：定时配置使用可视化时间选择，自动生成 Cron。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · UI 自动化"] --> B["场景管理"]
    B -->|"新增 / 编辑 / 复制"| C["场景弹窗"]
    B -->|"查看任务"| D["任务列表"]
```

![场景管理](images/screenshots/04-scene.jpg)

### 3.5 任务列表

- **定位**：查看某场景的历史执行任务。
- **元素**：「返回场景中心」「执行任务」按钮；表格列：任务详情（详情按钮）、状态、触发方式、当前阶段、结果归因、耗时。
- **交互**：状态与阶段分列展示，便于区分「执行完成但结果失败」与「执行中断」。

**界面关系**

```mermaid
flowchart LR
    A["场景管理 · 查看任务"] --> B["任务列表"]
    B -->|"执行任务"| C["Docker Runner"]
    B -->|"详情"| D["任务详情"]
```

![任务列表](images/screenshots/05-task-list.jpg)

### 3.6 任务详情

- **定位**：单次任务的完整证据页。
- **元素**：顶部「返回任务列表」「AI 分析」「重新执行」；结果总览（总数 / 通过 / 失败 / 跳过）；用例结果卡片（用例名、浏览器、耗时、「查看运行过程」）；阶段日志（准备环境 / 安装依赖 / 测试执行等，每段可「加载完整日志」「下载日志」）。
- **交互**：点击「AI 分析」唤起知知对该任务做故障归因。

**界面关系**

```mermaid
flowchart LR
    A["任务列表 · 详情"] --> B["任务详情"]
    B -->|"用例结果"| C["查看运行过程"]
    B -->|"阶段日志"| D["完整日志 / 下载"]
    B -->|"AI 分析"| E["知知对话框"]
    B -->|"重新执行"| F["任务列表"]
```

![任务详情](images/screenshots/06-task-detail.jpg)

### 3.7 巡页列表

- **定位**：管理巡页场景并触发巡检。
- **元素**：「模型配置」「新建巡页」按钮；表格列：名称（含目标页面）、模型配置（解析 / 规划 / 补全 / 判定四类模型）、执行限制（时长预算、页面文本上限）、总 Token 消耗、定时、最近执行时间、操作（执行 / 历史 / 编辑 / 复制 / 删除）。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · UI 自动化"] --> B["巡页列表"]
    B -->|"执行"| C["巡检任务"]
    B -->|"历史"| D["执行历史抽屉"]
    B -->|"模型配置"| E["模型 / 提示词配置抽屉"]
    B -->|"新建 / 编辑 / 复制"| F["巡页弹窗"]
```

![巡页列表](images/screenshots/07-patrol-list.jpg)

### 3.8 巡页执行历史

- **定位**：某个巡页场景的历次巡检汇总与明细。
- **元素**：汇总卡片（平均 Token 消耗、平均覆盖率、平均耗时）；明细表格列：序号、状态、用例（通过 / 失败 / 跳过）、耗时（min）、Token 消耗、覆盖率（可交互元素）、触发、创建时间、操作（详情 / 删除）。

**界面关系**

```mermaid
flowchart LR
    A["巡页列表 · 历史"] --> B["执行历史抽屉"]
    B -->|"详情"| C["巡页任务详情抽屉"]
    B -->|"删除"| D["二次确认"]
```

![巡页执行历史](images/screenshots/08-patrol-history.jpg)

### 3.9 巡页任务详情

- **定位**：单次巡检的结论、证据与模型日志。
- **元素**：头部（触发方式、开始时间、场景名、状态、入口 URL、用例数 / 通过 / 失败 / Token）；页签「概览 / 用例 / 模型日志」；概览含用例通过、元素覆盖、失败用例、LLM Token、保留期限、执行信息（审批人、开始 / 结束时间、当前阶段、入口页文本及是否截断、所用模型）。
- **规则**：模型日志仅超级管理员可见；用例默认只显示标题，展开后显示完整状态。

**界面关系**

```mermaid
flowchart LR
    A["执行历史 · 详情"] --> B["巡页任务详情抽屉"]
    B --> C["概览"]
    B --> D["用例"]
    B --> E["模型日志 · 仅超管"]
```

![巡页任务详情](images/screenshots/09-patrol-task-detail.jpg)

### 3.10 巡页模型配置

- **定位**：空间级模型接入与能力声明。
- **元素**：「模型」「提示词」两个页签；模型列表含名称、启用状态、模型 ID、Base URL、能力标签（视觉 / 工具 / JSON）、`maxTokens` 档位与 temperature、连接状态、「测试连接 / 编辑 / 删除」。
- **规则**：不提供平台默认模型，必须用户新建；`maxTokens` 仅 8k / 16k / 32k / 64k 四档。

**界面关系**

```mermaid
flowchart LR
    A["巡页列表 · 模型配置"] --> B["模型配置抽屉"]
    B -->|"模型页签"| C["新增 / 编辑 / 测试连接 / 删除"]
    B -->|"提示词页签"| D["提示词配置"]
```

![巡页模型配置](images/screenshots/10-patrol-model-config.jpg)

### 3.11 巡页提示词配置

- **定位**：规划 / 补全 / 判定 / 前置解析四类提示词的内置默认与自定义覆盖。
- **元素**：四张卡片，每张标注类型（PLAN / SUPPLEMENT / JUDGE / RESOLVE）与来源（内置默认 / 自定义），展示内容预览与「编辑」入口。
- **规则**：同一空间同一标签仅一份配置；删除自定义配置即恢复默认；内置安全防护段不可编辑。

**界面关系**

```mermaid
flowchart LR
    A["模型配置抽屉 · 提示词页签"] --> B["提示词配置"]
    B -->|"规划 / 补全 / 判定 / 前置解析"| C["编辑自定义"]
    C -->|"删除自定义"| D["恢复内置默认"]
```

![巡页提示词配置](images/screenshots/11-patrol-prompt-config.jpg)

### 3.12 Agent 管理（被评目标）

- **定位**：登记被评测对象。
- **元素**：「新增 Agent」按钮；表格列：名称、类型（内置 Agent / 外部 Agent / LLM 接口）、状态、能力（可离线 / 仅在线 Trace）、连接配置、操作（测试 / 编辑 / Trace / 删除）。
- **规则**：内置 Agent 相关操作仅超级管理员可见；外部 Agent 未配置离线 Endpoint 时只能参与在线评测。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · 模型评测"] --> B["Agent 管理"]
    B -->|"新增 / 编辑"| C["Agent 弹窗"]
    B -->|"测试"| D["连接检查"]
    B -.被引用.-> E["离线任务 / A/B 实验 / 在线监控"]
```

![Agent 管理](images/screenshots/12-eval-targets.jpg)

### 3.13 Prompt 管理

- **定位**：提示词版本托管与对外拉取地址。
- **元素**：左侧提示词列表（名称、`promptKey`、版本数、当前 ACTIVE 版本）；右侧版本表（版本 / 状态 / 类型 / 变更说明 / 创建时间 / 操作：查看、编辑、状态、删除）；底部「外部调用（Pull API）」卡片展示拉取地址与复制入口。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · 模型评测"] --> B["Prompt 管理"]
    B -->|"选择提示词"| C["版本列表"]
    C -->|"查看 / 编辑 / 状态 / 删除"| D["版本操作"]
    B -->|"外部调用"| E["Pull API 地址"]
    C -.被引用.-> F["A/B 实验强制注入"]
```

![Prompt 管理](images/screenshots/13-eval-prompts.jpg)

### 3.14 评测集管理

- **定位**：管理评测集与用例。
- **元素**：左侧评测集列表（内置 / 自定义、版本、样本数）；右侧详情含描述、标签、官方数据集地址、推荐评分器与用例表（ID / 输入 / 参考答案 / 关键词 / 参考上下文 / 查看）。
- **规则**：内置评测集只读；自定义评测集支持逐条新增与 JSONL 导入。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · 模型评测"] --> B["评测集管理"]
    B -->|"选择评测集"| C["用例列表"]
    C -->|"新增用例 / JSONL 导入"| D["用例弹窗"]
    B -.被引用.-> E["离线任务 / A/B 实验"]
```

![评测集管理](images/screenshots/14-eval-datasets.jpg)

### 3.15 离线任务列表

- **定位**：批量跑批的入口与结果概览。
- **元素**：「+ 启动评测」按钮；表格列：序号、Agent、评测集、状态、总分、创建时间、操作（结果 / 重跑 / 删除）。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · 模型评测"] --> B["离线任务列表"]
    B -->|"启动评测"| C["启动评测弹窗"]
    B -->|"结果"| D["离线结果抽屉"]
    B -->|"重跑 / 删除"| E["二次确认"]
```

![离线任务列表](images/screenshots/15-eval-offline-runs.jpg)

### 3.16 离线任务结果

- **定位**：单次离线评测的样本明细。
- **元素**：头部（状态、进度、总分）；样本表列：序号（可展开）、输入、Agent 输出、得分、耗时、Token 入 / 出、状态、链路（查看 Trace）；顶部提示「共 N 条样本结果」。

**界面关系**

```mermaid
flowchart LR
    A["离线任务列表 · 结果"] --> B["离线结果抽屉"]
    B -->|"展开行"| C["样本明细"]
    B -->|"查看 Trace"| D["Trace 详情抽屉"]
```

![离线任务结果](images/screenshots/16-eval-offline-results.jpg)

### 3.17 A/B 实验列表

- **定位**：管理实验配置、启动 / 终止 / 重跑实验。
- **元素**：「+ 新建实验」按钮；表格列：序号、实验名称（副行显示评测集与创建时间）、对照组、实验组、状态、结果（已产出 / 总用例）、操作（分析 / 启动或重跑或终止 / 编辑 / 删除）。
- **交互**：存在运行中实验时自动轮询；启动与重跑前二次确认并说明将清空上一次结果。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · 模型评测"] --> B["A/B 实验列表"]
    B -->|"新建 / 编辑"| C["实验配置弹窗"]
    B -->|"分析"| D["分析抽屉"]
    B -->|"启动 / 重跑 / 终止 / 删除"| E["二次确认"]
```

![A/B 实验列表](images/screenshots/17-ab-experiment-list.jpg)

### 3.18 A/B 实验新建 / 编辑弹窗

- **定位**：配置对照组、实验组与评分器。
- **分区**：
  1. 基础信息：实验名称、评测集、实验假设。
  2. 对照组：Agent、提示词（可留空表示沿用 Agent 自身提示词）、版本。
  3. 实验组：最多 4 组，每组同样由 Agent + 提示词 + 版本组成，可「+ 添加实验组」「移除」。
  4. 评分器配置：复用统一评分器编辑器。
- **规则**：保存前后端校验目标可用、评测集非空、至少一个评分器、内置 Agent 不支持注入提示词版本。

**界面关系**

```mermaid
flowchart LR
    A["实验列表 · 新建 / 编辑"] --> B["实验配置弹窗"]
    B --> C["基础信息"]
    B --> D["对照组"]
    B --> E["实验组 1-4"]
    B --> F["评分器"]
    F -->|"保存"| G["实验列表 · 草稿"]
```

![A/B 实验新建-基础信息与对照组](images/screenshots/18-ab-experiment-create-basic.jpg)

![A/B 实验新建-实验组与评分器](images/screenshots/19-ab-experiment-create-variants.jpg)

### 3.19 A/B 实验显著性分析

- **定位**：给出实验组相对对照组的统计结论。
- **元素**：头部概览（状态、评测集、进度、实验假设）；「变体统计」表（变体、Agent、提示词版本、有分样本、平均分、标准差、成功率、平均耗时、Token 合计）；「配对 t 检验」表（对比、配对样本、平均差值、t 值、p 值、95% 置信区间、效应量 dz、结论）。
- **规则**：配对样本不足 2 条不做检验；p < α（0.05）判定显著；结论标签区分「实验组更优 / 对照组更优 / 无显著差异」。

**界面关系**

```mermaid
flowchart LR
    A["实验列表 · 分析"] --> B["分析抽屉 · 显著性分析"]
    B --> C["变体统计"]
    B --> D["配对 t 检验"]
    D -->|"p 小于 α"| E["实验组 / 对照组更优"]
    D -->|"p 不小于 α"| F["无显著差异"]
```

![A/B 实验显著性分析](images/screenshots/20-ab-experiment-analysis.jpg)

### 3.20 A/B 实验样本结果

- **定位**：逐用例查看每个变体的输出与得分。
- **元素**：变体筛选下拉（全部 / 对照组 / 实验组 N）；表格列：用例序号、输入、变体、输出、得分（悬停显示评分器明细）、耗时、状态（失败时悬停显示错误）、链路（查看 Trace）。
- **交互**：同一用例的多个变体相邻展示，便于直接对比输出差异。

**界面关系**

```mermaid
flowchart LR
    A["分析抽屉 · 样本结果页签"] --> B["样本结果"]
    B -->|"变体筛选"| C["全部 / 对照组 / 实验组"]
    B -->|"查看 Trace"| D["Trace 详情抽屉"]
```

![A/B 实验样本结果](images/screenshots/21-ab-experiment-sample-results.jpg)

### 3.21 A/B 实验 Trace 详情

- **定位**：从实验结果下钻到 Langfuse 观测明细。
- **元素**：Trace 抽屉，展示输入 / 输出、Token、耗时、模型与标签（含 `ab_experiment_id`、`ab_group`、`ab_variant`、`prompt_version_id`）。

**界面关系**

```mermaid
flowchart LR
    A["A/B 样本结果"] --> B["Trace 详情抽屉"]
    C["离线结果抽屉"] --> B
    D["在线监控"] --> B
    B --> E["输入 / 输出 / Token / 标签"]
```

![A/B 实验 Trace 详情](images/screenshots/22-ab-experiment-trace-detail.jpg)

### 3.22 在线监控

- **定位**：生产请求的全链路观测与指标聚合。
- **元素**：「Trace 浏览器 / 在线策略」页签；筛选区（Agent、时间范围、Trace ID、状态、类别、查询按钮）；指标卡片（延迟 P50 / P95 / P99、Token 输入 / 输出、请求数、自动评分 P50 / P95）；Trace 列表（时间、名称、Trace ID、输入、输出、延迟、查看链路）。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · 模型评测"] --> B["在线监控"]
    B -->|"筛选 + 查询"| C["指标卡片"]
    B -->|"Trace 列表"| D["查看链路"]
    D --> E["Trace 详情抽屉"]
    B -->|"在线策略页签"| F["策略配置"]
```

![在线监控](images/screenshots/23-online-monitor.jpg)

### 3.23 空间审批

- **定位**：处理加入空间的申请。
- **元素**：表格列：申请 ID、申请人、申请权限、申请原因、状态、操作；无待处理申请时显示空态提示。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · 平台运维"] --> B["空间审批"]
    B -->|"通过 / 拒绝"| C["二次确认"]
    C --> D["成员生效"]
```

![空间审批](images/screenshots/24-space-approval.jpg)

### 3.24 用户管理

- **定位**：超级管理员的平台运维入口。
- **元素**：表格列：序号、用户（昵称 / 用户名）、角色、状态、注册时间、更新时间、操作（查看 / 编辑 / 更多）；同页提供注册开关。

**界面关系**

```mermaid
flowchart LR
    A["侧栏 · 平台运维 · 仅超管"] --> B["用户管理"]
    B -->|"查看 / 编辑"| C["用户弹窗"]
    B -->|"更多"| D["重置密码 / 删除"]
    B -->|"注册开关"| E["即时生效"]
```

![用户管理](images/screenshots/25-user-management.jpg)

### 3.25 AI 智能助手（知知）

- **定位**：对话式入口，用自然语言查询空间数据与排查故障。
- **元素**：悬浮按钮展开对话框；头部显示当前用户与空间、「清空」按钮；欢迎语与快捷问题（平台业务介绍 / 列出已有仓库 / 列出已有场景）；底部提示「AI 回答基于当前空间数据生成，仅供参考」。

**界面关系**

```mermaid
flowchart LR
    A["右下角悬浮入口"] --> B["知知对话框"]
    C["任务详情 · AI 分析"] --> B
    B -->|"提问"| D["ReAct 推理 + 工具调用"]
    D --> E["结构化回答 + Trace"]
```

![AI 智能助手](images/screenshots/26-ai-assistant.jpg)

---

## 4 关键交互流程

### 4.1 UI 自动化任务

```mermaid
flowchart LR
    A["仓库管理<br/>接入仓库与凭据"] --> B["场景管理<br/>分支/浏览器/定时"]
    B --> C["触发任务<br/>手动 / 定时 / Agent"]
    C --> D["Docker Runner<br/>准备→安装→测试→归档"]
    D --> E["任务详情<br/>用例结果 + 阶段日志 + 产物"]
    E --> F{"结果"}
    F -->|"失败"| G["AI 分析<br/>故障归因"]
    F -->|"成功"| H["下载产物 / 分享链接"]
```

### 4.2 巡页巡检

```mermaid
flowchart LR
    A["新建巡页<br/>入口页 + 补充入口 + 模型"] --> B["执行"]
    B --> C["入口快照 + 前置解析"]
    C --> D["LLM 规划用例"]
    D --> E["覆盖率补全"]
    E --> F["风险审批"]
    F --> G["用例执行 + 证据采集"]
    G --> H["视觉 / 规则判定"]
    H --> I["任务详情<br/>概览 / 用例 / 模型日志"]
```

### 4.3 离线评测与 A/B 实验

```mermaid
flowchart TD
    A["Agent 管理<br/>登记被评目标"] --> B["Prompt 管理<br/>版本与 ACTIVE"]
    A --> C["评测集管理<br/>用例与关键词"]
    B --> D["离线任务<br/>批量跑批 + 评分器"]
    C --> D
    B --> E["A/B 实验<br/>对照组 + 实验组 + 强制注入版本"]
    C --> E
    E --> F["逐用例并行执行<br/>对照组 vs 实验组"]
    F --> G["显著性分析<br/>配对 t 检验"]
    F --> H["样本结果<br/>输出 / 得分 / Trace"]
    D --> I["结果抽屉<br/>样本明细 + Trace"]
    A --> J["在线监控<br/>生产 Trace 聚合"]
```

---

## 5 页面与截图索引

| # | 页面 | 截图 |
|---|------|------|
| 1 | 登录 / 注册 | [01-login.jpg](images/screenshots/01-login.jpg) |
| 2 | 空间广场 | [02-space-plaza.jpg](images/screenshots/02-space-plaza.jpg) |
| 3 | 仓库管理 | [03-repository.jpg](images/screenshots/03-repository.jpg) |
| 4 | 场景管理 | [04-scene.jpg](images/screenshots/04-scene.jpg) |
| 5 | 任务列表 | [05-task-list.jpg](images/screenshots/05-task-list.jpg) |
| 6 | 任务详情 | [06-task-detail.jpg](images/screenshots/06-task-detail.jpg) |
| 7 | 巡页列表 | [07-patrol-list.jpg](images/screenshots/07-patrol-list.jpg) |
| 8 | 巡页执行历史 | [08-patrol-history.jpg](images/screenshots/08-patrol-history.jpg) |
| 9 | 巡页任务详情 | [09-patrol-task-detail.jpg](images/screenshots/09-patrol-task-detail.jpg) |
| 10 | 巡页模型配置 | [10-patrol-model-config.jpg](images/screenshots/10-patrol-model-config.jpg) |
| 11 | 巡页提示词配置 | [11-patrol-prompt-config.jpg](images/screenshots/11-patrol-prompt-config.jpg) |
| 12 | Agent 管理 | [12-eval-targets.jpg](images/screenshots/12-eval-targets.jpg) |
| 13 | Prompt 管理 | [13-eval-prompts.jpg](images/screenshots/13-eval-prompts.jpg) |
| 14 | 评测集管理 | [14-eval-datasets.jpg](images/screenshots/14-eval-datasets.jpg) |
| 15 | 离线任务列表 | [15-eval-offline-runs.jpg](images/screenshots/15-eval-offline-runs.jpg) |
| 16 | 离线任务结果 | [16-eval-offline-results.jpg](images/screenshots/16-eval-offline-results.jpg) |
| 17 | A/B 实验列表 | [17-ab-experiment-list.jpg](images/screenshots/17-ab-experiment-list.jpg) |
| 18 | A/B 实验新建（基础信息 / 对照组） | [18-ab-experiment-create-basic.jpg](images/screenshots/18-ab-experiment-create-basic.jpg) |
| 19 | A/B 实验新建（实验组 / 评分器） | [19-ab-experiment-create-variants.jpg](images/screenshots/19-ab-experiment-create-variants.jpg) |
| 20 | A/B 实验显著性分析 | [20-ab-experiment-analysis.jpg](images/screenshots/20-ab-experiment-analysis.jpg) |
| 21 | A/B 实验样本结果 | [21-ab-experiment-sample-results.jpg](images/screenshots/21-ab-experiment-sample-results.jpg) |
| 22 | A/B 实验 Trace 详情 | [22-ab-experiment-trace-detail.jpg](images/screenshots/22-ab-experiment-trace-detail.jpg) |
| 23 | 在线监控 | [23-online-monitor.jpg](images/screenshots/23-online-monitor.jpg) |
| 24 | 空间审批 | [24-space-approval.jpg](images/screenshots/24-space-approval.jpg) |
| 25 | 用户管理 | [25-user-management.jpg](images/screenshots/25-user-management.jpg) |
| 26 | AI 智能助手 | [26-ai-assistant.jpg](images/screenshots/26-ai-assistant.jpg) |

### 5.1 截图总览（全部 26 张）

所有截图已在第 3 章各模块内嵌展示；此处集中列出，便于按页检索与点击查看大图（不再重复加载图片，避免预览器资源超限）。

| # | 页面 | 截图 |
|---|------|------|
| 1 | 登录 / 注册 | [查看大图](images/screenshots/01-login.jpg) |
| 2 | 空间广场 | [查看大图](images/screenshots/02-space-plaza.jpg) |
| 3 | 仓库管理 | [查看大图](images/screenshots/03-repository.jpg) |
| 4 | 场景管理 | [查看大图](images/screenshots/04-scene.jpg) |
| 5 | 任务列表 | [查看大图](images/screenshots/05-task-list.jpg) |
| 6 | 任务详情 | [查看大图](images/screenshots/06-task-detail.jpg) |
| 7 | 巡页列表 | [查看大图](images/screenshots/07-patrol-list.jpg) |
| 8 | 巡页执行历史 | [查看大图](images/screenshots/08-patrol-history.jpg) |
| 9 | 巡页任务详情 | [查看大图](images/screenshots/09-patrol-task-detail.jpg) |
| 10 | 巡页模型配置 | [查看大图](images/screenshots/10-patrol-model-config.jpg) |
| 11 | 巡页提示词配置 | [查看大图](images/screenshots/11-patrol-prompt-config.jpg) |
| 12 | Agent 管理 | [查看大图](images/screenshots/12-eval-targets.jpg) |
| 13 | Prompt 管理 | [查看大图](images/screenshots/13-eval-prompts.jpg) |
| 14 | 评测集管理 | [查看大图](images/screenshots/14-eval-datasets.jpg) |
| 15 | 离线任务列表 | [查看大图](images/screenshots/15-eval-offline-runs.jpg) |
| 16 | 离线任务结果 | [查看大图](images/screenshots/16-eval-offline-results.jpg) |
| 17 | A/B 实验列表 | [查看大图](images/screenshots/17-ab-experiment-list.jpg) |
| 18 | A/B 实验新建（基础信息 / 对照组） | [查看大图](images/screenshots/18-ab-experiment-create-basic.jpg) |
| 19 | A/B 实验新建（实验组 / 评分器） | [查看大图](images/screenshots/19-ab-experiment-create-variants.jpg) |
| 20 | A/B 实验显著性分析 | [查看大图](images/screenshots/20-ab-experiment-analysis.jpg) |
| 21 | A/B 实验样本结果 | [查看大图](images/screenshots/21-ab-experiment-sample-results.jpg) |
| 22 | A/B 实验 Trace 详情 | [查看大图](images/screenshots/22-ab-experiment-trace-detail.jpg) |
| 23 | 在线监控 | [查看大图](images/screenshots/23-online-monitor.jpg) |
| 24 | 空间审批 | [查看大图](images/screenshots/24-space-approval.jpg) |
| 25 | 用户管理 | [查看大图](images/screenshots/25-user-management.jpg) |
| 26 | AI 智能助手 | [查看大图](images/screenshots/26-ai-assistant.jpg) |

---

## 6 维护约定

1. 页面新增或改版时，同步替换对应截图并更新本文件的「元素 / 交互 / 规则」描述。
2. 页面跳转关系变化时，同步更新 2.7 页面关系总览与对应模块的「界面关系」图。
3. 截图统一使用真实环境截取，不使用设计稿替代，避免文档与实现脱节。
4. 截图文件统一放在 `docs/images/screenshots/`，命名保持 `序号-页面英文名.jpg`。
5. 截图统一压缩为 1024×640（JPEG 质量 82），控制文档体积与预览器图片内存占用；本文件第 3 章内嵌全部截图，第 5 章只保留链接，避免重复加载。
