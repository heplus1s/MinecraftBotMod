# 模型适配规划

## 当前测试入口

Ollama 与 Minecraft 服务端同机运行。接入固定 `127.0.0.1`，默认端口 `11434`，不经过 HTTP 代理、不跟随跳转。BotMod 默认不开模型。在启动 Minecraft **服务端**的 PowerShell 会话中设置变量，再运行原有服务端启动脚本：

```powershell
ollama list
$env:SOCIETYBOTS_OLLAMA = "1"
$env:SOCIETYBOTS_OLLAMA_FAST_MODEL = "qwen3:30b-a3b"
$env:SOCIETYBOTS_OLLAMA_PLANNER_MODEL = "qwen3.8:27b"
$env:SOCIETYBOTS_OLLAMA_FAST_TIMEOUT_MS = "6000"
$env:SOCIETYBOTS_OLLAMA_PLANNER_TIMEOUT_MS = "45000"
$env:SOCIETYBOTS_OLLAMA_FAST_NUM_CTX = "8192"
$env:SOCIETYBOTS_OLLAMA_PLANNER_NUM_CTX = "16384"
$env:SOCIETYBOTS_OLLAMA_PLANNER_THINK = "1"
$env:SOCIETYBOTS_OLLAMA_PORT = "11434"
$env:SOCIETYBOTS_OLLAMA_CHAT = "1"
$env:SOCIETYBOTS_OLLAMA_PLAN = "1"
```

`SOCIETYBOTS_OLLAMA=1` 仍是总开关。旧 `SOCIETYBOTS_OLLAMA_MODEL` 只作为 fast 标签的后备；显式 FAST_MODEL 优先，planner 独立使用自己的标签。fast 固定 `think=false`；planner 默认 `think=true`，可用 PLANNER_THINK=0 关闭。think 使用 Ollama chat 的顶层字段；不支持该字段而拒绝请求的服务会进入规则回退。timeout 允许 1–120000 ms，num_ctx 允许 1–131072；格式或范围无效时整个模型适配器禁用。两个标签都只允许本地模型名。

模型名要与 `ollama list` 一致，端口要与本机 Ollama 服务一致。若由其他账号或 Windows 服务启动 Fabric，应在该进程的环境中设置。建议在 **Ollama 自己的进程**关闭云功能（`OLLAMA_NO_CLOUD=1`）并重启 Ollama；BotMod 不接远程模型。

| 入口 | 行为 |
|---|---|
| `/botmod status` | 查看登记在线数和聊天/规划配置开关，不代表模型已连通 |
| 普通聊天输入 `@Bot用户名 你在做什么？` | 已登记、在线、无管理权限的 Bot 私下回复，不能借聊天下达交易、授权或任务 |
| `/botmod plan-test mine`、`unload`、`blocked` | 仅管理员；模拟可采、可入库和受阻场景，不读聊天、不改变世界 |
| `/botmod plan-test preference <Bot用户名>` | 仅管理员；在两种工作都可选的模拟场景中对照居民偏好 |

默认仅发送本次点名。确需公开聊天上下文时，先告知测试服玩家，再设 `SOCIETYBOTS_OLLAMA_PUBLIC_CONTEXT=1`，最多传最近八条公开聊天；私聊与命令不进入缓冲。规划只给模型布尔状态、允许目标和偏好。请求使用 [Ollama /api/chat](https://docs.ollama.com/api/chat) 的 JSON schema；planner 只接受 `{"goal":"MINE"}`、`{"goal":"UNLOAD"}` 或 `{"goal":"STOP"}`，再通过 PlanGate 按观测和有效期判断是否采纳。当前 planner 入口是上述模拟规划命令，仅读提案，不执行。planner supplier 在独立 daemon 线程池运行；服务端 tick 只对 isDone 的 future 调用 getNow 并验证。fast 用于注册生存技能、聊天意图和既有受约束的高层选择；聊天意图为 SILENT/GREET/ACKNOWLEDGE/WAIT，具体台词由服务端提供。

两路共享 ModelLanes 全局并发上限（SOCIETYBOTS_MODEL_PARALLEL=1–4，默认 2）、4 个等待位置和 2000 ms 排队期限；每个居民每个 lane 最多一个请求。模型请求与 future 分别使用该路的毫秒超时。遇忙、响应无效或超时采用现有规则/安全暂停；不从失败响应写世界、物品或账本。生存请求在 tick 轮询后经 SurvivalBrain.complete 校验，继续走原有 requestSkill 与执行权限门禁。

两路均不能返回路径、逐 tick motor、挖掘/放置单步、RCON、命令或 URL。已确认工单的微步骤由服务端已有候选列表和执行门禁处理，不再调用模型；单块模型试验入口安全暂停。目录模板直接建造仍使用原有路径；旧自由模块坐标提案暂停，Stage 2 不增加 DAG 执行器。

以下为接入边界：

- chat(ChatInput) -> Intent：普通对话只返回枚举，服务端提供固定台词。
- plan(Observation, AllowedCapabilities, CostBudget) -> ProposedPlan：可提高层目标或工程 DAG 节点；只返回带 schema 版本、观测版本、过期时间和候选目标引用的计划。不得返回任意命令或 URL。
- Ollama：使用本机预配置地址；远程 OpenAI-compatible 后端用单独适配器，管理员明确配置 HTTPS 主机、模型及仅保存在环境或密钥存储中的 API Key；不跟随重定向。禁止模型改服务地址。
- 本地公开聊天与远程共享必须分别开关。远程默认禁用原始聊天；需要启用时，先说明提供方、范围和用途并按服务器授权处理。优先发脱敏任务摘要，不把聊天日志、银行账号、管理员指令或玩家凭据放入请求。
- 模型与主游戏线程隔离，分开限流、超时和计费。先用单 P40 单并发测试，测队列、推理耗时和服务器 MSPT。超时使用本地规则/安全暂停。
- 提案过期或每步状态变化时重新验证使用权限、交易上限与数据版本；模型不能审批购买领地。对外服务故障时，不改变资产，也不重新执行已提交的交易。

真实的采购、领地审批、出入库与工作任务不是聊天工具。服务端适配相应模块前，模型不拥有这些能力。
