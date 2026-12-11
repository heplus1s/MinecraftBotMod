# Stage1 Case1：地面交互站位与原木路由

基线：`dev/0.2.0-project-planner` 的 `6c741a8`。输入为
`codex_logs/t497u_case1_6c741a8_evidence.md` 及已有 chop/footing 修复记录。
本次只做离线修复与验证，实机 Case1 未运行。

## 根因与改法

- `SurvivalWalk` 原先只枚举交互目标的四条轴线，遗漏斜向位置、头顶原木下方位置和部分地面高度；随后只向网关提交最近的单个站位。可站立不等于路径连通，孤立站位会消耗重试并掩盖其它可达站位。现在枚举捕获窗口内、四格眼距中的完整站位集合，保留实时权限、身体空间、射线和支撑检查，优先地面候选，并把同组候选一起交给异步 A*。空路径的 FOUND 结果以实际原点为站位，继续已有居中检查。
- 附近交互原先用三维距离分支，高树冠可能进入普通精确移动分支。现在按水平捕获范围判定附近交互。原木选择仍优先当前可直接交互的原木，再选低处树干；高于当前脚位四格、尚不可直接交互的原木暂缓，保留在 survey 中。某根原木的路径失败继续保留其它原木的机会。
- 证据中的高目标标为 `routine=SCOUT`，单凭该行不能认定它是原木任务。采木/制工具技能内的 scout 回退现在要求目标高度距当前脚位至多一格，且脚下为树叶或原木的点不予采用。独立 explore 的候选范围保留。
- 普通分段原先优先当前高度，并只尝试一个投影列。现在优先向目标高度推进，远处中间段同时考虑投影列的相邻列，将同高度候选交给网关；附近终点保留精确 X/Z。普通分段无候选使用 `no_segment_stance`，交互分支无候选才使用 `no_interaction_stance`。

`PathGateway` 增加多目标提交重载：在提交线程复制候选集合，工作线程仍只接收不可变 snapshot 和坐标。启发函数取各目标的最小距离，沿用节点上限、全局 TickBudget、移动原语与权限/支撑规则。路径执行仍逐步重查 live world；脚底接触恢复、破坏权限和原版采集调用保持原有门禁。对同一组交互候选的无路结果重试时保留地面候选，不逐次把它们淘汰成树冠目标。

## 验证与范围

新增行为回归覆盖斜向/下方站位、真实射线几何、孤立最近站位、多目标同格成功、地面优先、禁止跨越缺失/被拒绝的支撑、预算耗尽、y=77 下行选高、绕过中间障碍、资源 scout 高树冠过滤，以及地面三次模拟手砍。另核验生产适配器实际传入多目标集合。最先添加的三项回归在基线全部失败；完整计数、退出状态、commit、jar 与 SHA-256 见 `codex_logs/t497u_case1_stance_route_DONE.txt`。

验证使用现有 Java 17：

```sh
JAVA_HOME=/tmp/t470u-java17/jdk-17.0.21.1+2/Contents/Home ./gradlew --no-daemon --rerun-tasks coreChecks test
JAVA_HOME=/tmp/t470u-java17/jdk-17.0.21.1+2/Contents/Home ./gradlew --no-daemon remapJar
```

三次切割的进度和方块移除均为离线夹具输入；真实 `harvested_wood` 和掉落收集需后续隔离实机 QA 确认。生产改动限于 `IndependentAutonomy`、`SurvivalWalk`、`PathGateway`；赎回、银行与 `ModuleAccounts.authenticated()` 调用链保持基线内容。main/origin/main 保持 `4c8b1d1`。

`pathQueueDepth` 来自 `ThreadPoolExecutor.getQueue().size()`，只计等待任务，不计正在搜索的任务。单 Bot 请求被空闲 worker 立即接走时可一直为 0；节点扩展仍由实际搜索消耗 TickBudget 并计数。本次保留这些计数语义。
