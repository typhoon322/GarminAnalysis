# Garmin Personal Data 本地化应用 — 开发需求指导文档

**版本**：1.0  
**目标读者**：AI 开发 Agent / 全栈工程师  
**交付形态**：可本地运行的开源工具集，包含 MCP 服务器、同步管道、只读仪表盘、自动化工作流示例

## 1. 项目定位与硬性约束

### 1.1 你要构建什么

一个**本地优先**的 Garmin 个人数据应用层，让用户能够：与自己的 Garmin 数据自然语言对话、在完全自托管的仪表盘上可视化长期趋势、将 Garmin 数据与其他健康源（Strava、Oura 等）关联分析，并通过自动化规则让洞察主动送达。

### 1.2 三条不可违反的约束（Agent 必须内化）

**约束 A：Personal API 是只读的。** Garmin 官方 Personal API 当前仅暴露 26 个 GET 端点，覆盖活动、睡眠、HRV、身体电量、压力、血氧等，但**不支持任何写入操作**。任何“AI 写训练计划到手表达表”的能力，都只能通过非官方会话（garminconnect 库）或明确标注的第三方写工具实现，且必须设计为**默认关闭、人工确认后执行**的附加模块，不得作为核心链路的默认行为。

**约束 B：限流策略决定系统节奏。** Garmin 的限流不是“建议”，而是硬性工程约束。**最小轮询间隔 15 分钟**；首次遇到 429 时，指数退避（1m → 2m → 4m → 8m），最多重试 4 次；**10 分钟内出现第二次 429，必须硬停止（HARD HALT），不自动重试**——因为这会触发账户级锁定，锁定周期可达 48–72 小时，且只有人工操作才能解除。任何同步调度器、MCP 工具调用、仪表盘刷新逻辑，都必须把这条策略作为最高优先级的运行时规则来执行。

**约束 C：冷启动不走 API 回填。** 新用户的历史数据初始化，**优先使用 Garmin 的“导出你的数据”（GDPR export）**。GDPR 导出包是完整的账户转储，对 API 限流零消耗；API 回填仅作为 GDPR 导出不可用时的降级路径，且必须以后台任务形式运行，严格尊重 15 分钟轮询下限。

## 2. 系统架构与数据层

### 2.1 推荐架构链路

```
Garmin Personal API ──→ 同步器（限流感知）──→ SQLite（本地归档）
                                              │
                    ┌─────────────────────────┼─────────────────────────┐
                    ▼                         ▼                         ▼
              MCP 服务器                仪表盘后端（FastAPI）       自动化调度器
              （stdio/HTTP）                  │                    （n8n / 内置 cron）
                    │                         ▼                         │
              AI 客户端（Claude、         Astro / 前端            邮件 / Webhook
              Cursor、ChatGPT 等）        （只读查询）              / 推送通道
```

该链路参考 GarSync 的已验证模式：`Garmin Cloud → CLI → SQLite → FastAPI → Astro Dashboard`，SQLite 使用 WAL 模式以支持同步写入期间仪表盘仍可响应读取。MCP 服务器和仪表盘**共享同一份 SQLite 归档**，避免重复同步和重复限流消耗。

### 2.2 SQLite schema 设计要求

Agent 需要设计至少以下核心表（字段类型以 Garmin 实际返回为准，所有字段允许 NULL，因为 Garmin 会省略不适用于该用户/设备/日期的字段）：

| 表名 | 用途 | 关键字段建议 |
|---|---|---|
| `daily_summary` | 每日汇总 | `date`, `steps`, `resting_hr`, `stress_avg`, `body_battery_high/low`, `calories` |
| `sleep` | 睡眠 | `date`, `sleep_score`, `deep_s`, `light_s`, `rem_s`, `awake_s`, `overnight_hrv` |
| `hrv` | HRV 趋势 | `date`, `last_night_avg`, `weekly_avg`, `status` |
| `activities` | 活动列表 | `activity_id`, `start_time`, `sport`, `duration`, `distance`, `avg_hr`, `training_load` |
| `activity_details` | 活动明细（按需写入） | `activity_id`, `splits_json`, `hr_zones_json`, `power_json` |
| `sync_log` | 同步台账 | `endpoint`, `last_synced_date`, `status`, `429_count_window` |

`sync_log` 是限流纪律的持久化载体：**429 计数和窗口状态必须跨进程存活**，不能只放在内存中。参考 hevy2garmin 的做法，将限流状态写入数据库的键值表，进程重启后仍能恢复冷却逻辑。

### 2.3 同步器的限流感知设计（核心模块）

同步器是一个**独立运行的 Python 进程/CLI**，不嵌入 MCP 服务器或仪表盘进程中运行（避免多进程并发触发限流）。Agent 需要实现：

1. **全局速率门控**：任何对 Garmin 端点的调用前，检查 `sync_log` 中最近一次调用的时间戳，强制间隔 ≥ 15 分钟。支持用户手动触发“立即同步”，但该操作本身也消耗同一速率预算，需在 UI 中明确提示。
2. **分级退避状态机**：
   - 收到 429 且窗口内首次：读取 `Retry-After`（如有），执行指数退避，退避序列硬编码为 `[60, 120, 240, 480]` 秒，附加随机 jitter。
   - 10 分钟窗口内第二次 429：**立即停止所有自动请求**，将状态写入 `sync_log` 并标记 `hard_halt_until = now + 72h`，在 UI 和日志中输出明确的“需要人工介入”提示。
   - 成功调用后，清除当前窗口的 429 计数。
3. **同步范围切片**：不同端点有不同的单次查询跨度限制（例如 steps 端点通常限制 28 天，sleep 端点限制 31 天）。同步器需要根据端点自动将长日期范围切分为合规的请求序列，并在每个切片之间执行速率门控。

## 3. 功能模块需求

### 模块 A：MCP 服务器（AI 自然语言数据接口）

**目标**：让任何支持 MCP 的 AI 客户端（Claude Desktop、Cursor、VS Code、ChatGPT 等）通过自然语言查询本地 SQLite 归档，**不直接调用 Garmin API**，从而将 AI 查询与限流预算完全解耦。

**接口契约（Agent 应实现的工具列表）**：

| 工具名 | 用途 | 输入参数（示例） | 返回 |
|---|---|---|---|
| `garmin_get_day` | 单日全景（睡眠+HRV+身体电量+压力+活动摘要） | `date: YYYY-MM-DD` | 结构化 JSON |
| `garmin_get_trend` | 单一指标的时间趋势 | `metric`, `granularity: day/week`, `start_date`, `end_date` | 时间序列 |
| `garmin_compare_periods` | 两个日期区间的并排对比 | `metric`, `period_a`, `period_b` | 对比摘要 |
| `garmin_get_baseline` | 指标的个人基线/参考范围 | `metric`, `lookback_days` | 基线与当前偏离度 |
| `garmin_list_activities` | 活动列表（按日期/运动类型过滤） | `sport?`, `start_date?`, `limit?` | 活动摘要列表 |
| `garmin_get_activity` | 单次活动详情（心率区间、分段、功率等） | `activity_id` | 详细 JSON |
| `garmin_query` | **只读 SQL 逃生舱**：对 SQLite 执行 SELECT，仅允许读操作 | `sql: SELECT ...` | 查询结果（需校验不含 INSERT/UPDATE/DELETE/DROP） |
| `garmin_show_chart` | 生成适合 AI 客户端展示的图表数据（JSON 格式的 series） | `metric`, `start_date`, `end_date` | Chart-ready JSON |

上述工具集参考了 `garmin-personal-mcp` 和 `garmin-connect-personal-mcp` 的已有设计模式，特别是 `garmin_query` 的只读 SQL 能力已被验证能够回答“我跑步的那几天睡眠分数是否更高”这类交叉分析问题。

**Agent 实现要求**：
- 工具定义遵循 MCP 标准 schema，支持 **stdio** 传输（Claude Desktop / Cursor）和可选 **Streamable HTTP** 传输（自托管场景）。
- 所有工具**默认只读**，不包含任何写入 Garmin 端点的能力。
- 响应需做“模型友好”处理：日级样本数组（如全天心率逐点数据）默认省略，仅当调用方显式请求 `include_samples: true` 时返回，避免将过大的 payload 推入 AI 上下文窗口。
- `garmin_query` 必须实现 SQL 白名单校验：解析语句，拒绝任何包含 `INSERT`、`UPDATE`、`DELETE`、`DROP`、`ALTER`、`CREATE` 的请求，并强制在只读连接上执行。

**验收标准**：Agent 在交付时需提供一个可运行的 MCP 服务器，用户通过 `uvx <package> auth`（或等价命令）存入 Personal API Key 后，在 Claude Desktop 或 Cursor 中配置 MCP server 条目即可使用；对“最近7天睡眠趋势”的查询，应返回结构化数据且不触发任何 Garmin API 调用（全部从本地 SQLite 读取）。

### 模块 B：自托管只读仪表盘

**目标**：提供一个完全本地运行、不依赖佳明云端的可视化界面，支持长期趋势、恢复评分、训练负荷比（ACWR）等官方 App 难以深度定制的视图。

**技术栈选择（Agent 可在以下两种中择一，建议优先 A）**：

**方案 A（推荐，与 GarSync 模式一致）**：SQLite → FastAPI → Astro + Chart.js。GarSync 已验证该组合可在低功耗硬件（< 200MB RAM）上运行，SQLite WAL 模式保证同步与读取并发安全。

**方案 B（如果用户已有 Grafana 偏好）**：SQLite / InfluxDB → Grafana。可参考 `garmin-grafana` 的 Docker 化方案，但需注意该方案通常使用 garminconnect 的非官方会话而非 Personal API，Agent 在实现时应将数据源适配为本地 SQLite 而非直接连接 Garmin 服务器。

**必须包含的面板（Agent 交付时至少实现前四项）**：
1. **恢复总览**：身体电量、HRV 状态、睡眠分数、静息心率，支持 7/30/90 天窗口切换。
2. **睡眠阶段分解**：深/浅/REM/清醒的堆叠面积图，叠加睡眠分数趋势线。
3. **训练负荷与恢复平衡**：ACWR（急慢性负荷比）、活动类型分布、负荷/恢复散点。
4. **HRV 与静息心率趋势**：双轴折线图，个人基线带（如 ±1 SD 阴影区域）。
5. （可选）活动地图热力图：如有 GPS 数据，渲染活动轨迹的密度热力图。

**验收标准**：仪表盘在 `localhost` 可访问，所有数据从本地 SQLite 读取，**页面加载不触发任何对 Garmin 端点的网络请求**。在同步器正在写入 SQLite 时，仪表盘读取不应被阻塞或抛出数据库锁错误（WAL 模式的直接验证）。

### 模块 C：跨源关联分析（Garmin + 其他数据源）

**目标**：打破 Garmin 的数据孤岛，让用户能够提出“Garmin 数据 × 其他生活数据”的交叉问题。

**Agent 应实现的抽象层**：

设计一个 **`HealthSourceAdapter`** 接口，每个数据源实现同一组方法：

```
interface HealthSourceAdapter:
    name: string
    get_daily_metrics(date_range) -> DataFrame-like
    get_activities(date_range, filters) -> list
    get_time_series(metric, date_range) -> Series-like
```

首先实现 **GarminAdapter**（基于本地 SQLite 归档，不直连 Garmin API）。然后至少提供一个**第二个适配器**作为参考实现，建议选择 **StravaAdapter**（活动数据）或 **OuraAdapter**（睡眠/准备度数据），因为这两个源在开源社区中已有可参考的集成模式。

**关联分析的核心工具/端点**：
- `correlate(source_a_metric, source_b_metric, date_range, lag_days?)`：计算两个指标在给定窗口内的相关性，支持可选的滞后天数（例如“跑步日的次日睡眠分数是否更低”）。
- `join_timeline(sources, metrics, date_range)`：返回一个对齐的时间轴，各源指标作为列，供 AI 或用户进一步分析。

**设计约束**：第二个适配器的数据**不要求与 Garmin 处于同一 SQLite 文件中**。Agent 可以实现为独立的只读连接或跨库 JOIN，但必须在查询层完成对齐，而不是要求用户预先导入到同一个表。跨源分析的调用**不消耗 Garmin API 限流预算**，因为 Garmin 侧数据始终从本地归档读取。

**验收标准**：能够回答“过去 90 天中，我的 Garmin 训练负荷与 Oura 准备度分数之间是否存在负相关”这类问题，返回相关系数和样本量，且全程不触发 Garmin API 调用。

### 模块 D：主动式自动化工作流

**目标**：让洞察主动到达用户，而不是用户反复打开仪表盘。

**Agent 需要交付两个自动化原语**：

**D1. 定制晨报生成器**  
一个可定时运行的脚本（cron / 系统调度器 / 内置 scheduler），在每个自然日早晨执行以下逻辑：
1. 从本地 SQLite 拉取用户**前一日**的睡眠、HRV、身体电量、压力、活动摘要。
2. 计算与个人基线的偏离（例如 HRV 低于基线 1 SD 以上标红）。
3. 生成一份简洁的文本/HTML 简报，包含“恢复状态一句话判断 + 关键指标 + 当日训练建议（基于训练负荷与恢复的简单规则，不要求 LLM）”。
4. 通过用户配置的通道推送：**邮件（SMTP）** 为首选，Webhook 为备选。

参考 `garmin-grafana-n8n` 的已验证模式：n8n 工作流每周分析过去 7 天数据，并将个性化训练建议通过邮件送达。如果 Agent 选择 n8n 作为编排引擎，应提供一个预构建的 workflow JSON 模板，通过 HTTP Request 节点从仪表盘的 FastAPI 端点拉取数据，而不是让 n8n 直接访问 Garmin API。

**D2. 阈值触发警报器**  
一个轻量级的规则引擎，支持用户定义简单条件并在满足时推送通知。Agent 应实现至少以下内置规则模板：
- **过度训练风险**：`ACWR > 1.5` 且 `HRV 连续 3 天低于基线` → 推送“建议降低训练强度”。
- **恢复窗口**：`身体电量夜间充电 < 40` 且 `睡眠分数 < 60` → 推送“优先恢复”。
- **数据缺失警报**：`最近一次成功同步距今 > 48 小时` → 推送“同步管道可能中断”（用于监控同步器自身的健康状态）。

规则配置以 YAML 或 JSON 文件形式存在，Agent 需提供至少 3 个开箱即用的规则示例。

**验收标准**：晨报生成器可在不调用任何 Garmin API 的情况下，基于本地 SQLite 生成一份包含前一日数据的简报并通过 SMTP 发送（使用测试 SMTP 服务器验证）；阈值触发警报器在模拟数据写入后，能够在下一个调度周期内触发对应的通知。

## 4. 非功能约束清单（Agent 必须在代码中可验证地落实）

| # | 约束 | 验证方式 |
|---|---|---|
| N1 | **默认只读**：核心 MCP 工具和仪表盘不包含任何写入 Garmin 端点的调用 | 代码审查 + 网络请求日志中无 POST/PUT/DELETE 到 Garmin 域名 |
| N2 | **15 分钟轮询下限**：同步器的两次 Garmin API 调用之间强制间隔 ≥ 900 秒 | 单元测试：mock 时钟，验证门控逻辑 |
| N3 | **二次 429 硬停止**：10 分钟窗口内第二次 429 后，`sync_log.hard_halt_until` 被写入，后续调用被阻断 | 集成测试：模拟 429 响应，验证状态机转换 |
| N4 | **凭据最小化**：Personal API Key 仅存储在本地（环境变量 / 系统钥匙串 / 加密文件），不写入代码仓库，不通过网络传输到非 Garmin 域名 | 扫描交付物中的硬编码密钥；检查 Key 的存储路径 |
| N5 | **冷启动走 GDPR**：首次全量数据导入的默认路径是 GDPR 导出包解析，而非 API 回填 | 文档中提供 GDPR 导入 CLI 命令；API 回填需显式 `--allow-api-backfill` 才启用 |
| N6 | **本地可运行**：整个系统在单机 `localhost` 上可启动，不依赖任何云托管中间服务（除用户配置的 SMTP 和可选 AI 客户端外） | Docker Compose / make 一键启动验证 |

## 5. 交付物清单

Agent 完成开发后，应交付以下内容：

1. **代码仓库**：包含同步器、MCP 服务器、仪表盘后端与前端、自动化脚本，附 `README.md` 和 `docker-compose.yml`（或等价的一键启动配置）。
2. **GDPR 导入工具**：一个 CLI 命令，接受 Garmin GDPR 导出包的路径，解析并填充 SQLite 归档。这是用户第一天使用系统的入口。
3. **MCP 配置示例**：针对 Claude Desktop 和 Cursor 的 `mcp.json` 配置片段，用户复制即可使用。
4. **自动化模板**：至少一份晨报规则配置和一份阈值警报规则配置，附带使用说明。
5. **测试套件**：覆盖 N2（速率门控）、N3（429 状态机）、`garmin_query` 的 SQL 白名单校验，以及 MCP 工具在无 API 调用情况下的数据返回正确性。
6. **运维文档**：说明如何轮换 Personal API Key、如何从硬停止状态恢复、如何备份 SQLite 归档，以及当 Garmin API schema 变更时的适配指引。

**给 Agent 的最后一条原则**：这份文档的优先级顺序是 **约束 > 数据层 > 功能**。如果某个功能需求与第 1 节的硬性约束冲突，以约束为准；如果某个实现选择会提高触发 Garmin 限流的风险，选择更保守的路径。Garmin Personal API 是一个“窄而深”的接口——26 个只读端点加上严格的限流纪律，决定了正确的架构不是“更频繁地拉取”，而是“**拉取一次，本地复用到底**”。
