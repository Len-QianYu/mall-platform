# Agent 可观测性与修改前测评

后台 `/admin/observability` 提供“运行追踪”和“修改时模型测评”两个独立开关，默认均关闭，管理员和超级管理员可修改。配置原子保存到 `OBSERVABILITY_CONFIG_PATH`（默认 `ai-project/data/observability-config.json`），重启后恢复；Java `/admin/ai/observability/config` 复用模型状态服务配置与凭据代理 Python 内部接口，服务凭据不进入浏览器。

运行追踪开启后，`/chat` 与 `/chat/stream` 通过 `X-Chat-Trace-Id` 返回请求追踪标识，Python 直接在运行服务的终端输出中文日志，不创建 JSONL 文件或追踪日志目录。工具、模型和 API 完成时显示状态和耗时，请求结束时显示实际执行顺序与总耗时。每行的 `#编号` 是当前 Python 进程内的请求序号，并发请求各自独立；汇总行附 trace ID，可与响应头对应。工具停用、调用失败和请求取消分别显示“阻止”“失败”“取消”，不打印用户问题、回答、工具参数或凭据。

关闭运行追踪后，新请求跳过追踪对象、回调采集、追踪响应头和终端日志；在途请求按开始时设置完成。追踪不会额外调用模型，`stream_usage` 仅读取提供方返回的用量。追踪统一使用后台保存的配置，旧 `TELEMETRY_ENABLED`、文件路径和轮转配置不再使用。静态提示词版本及普通回归始终保留。显式离线模型评测仍收集自身的隔离追踪并保存评测报告，以便核验路由和断言，不输出客服运行追踪。

`[提示]` 显示实际使用的提示词名称与版本；进程第一次使用时显示当前版本，后续观察到版本切换时显示旧版到新版，不伪造版本变化。静态提示词仍通过缓存加载，修改活动版本后需重新加载。`[模型]` 另显示提供方返回的实际 Token 总量。超过 `TELEMETRY_MAX_SPANS` 时显示省略步骤数量。终端关闭或输出失败不会阻断客服请求。

## 终端日志与提示词

在 Python 服务的运行终端直接查看，以下为格式示例，编号、版本、步骤和耗时均以实际运行数据为准：

```text
[工具] #1024 search_knowledge -> 成功 0.08s
[提示] #1024 agent 版本 v12 -> v13
[追踪] #1024 检索 -> 生成 -> 回答 | 成功 1.20s | trace <ID>
[测评] 改动前跑 7 道题（真实模型，smoke）
[测评] 1/7 product_budget_1 -> 通过
```

汇总按实际调用顺序显示；例如模型先选择工具、再检索并回答时为“生成 → 检索 → 生成 → 回答”。没有执行检索时不显示“检索”，失败或取消时不宣称回答成功。

在 `ai-project/` 运行：

```powershell
uv run python -m prompts list
uv run python -m prompts show agent --version v1
```

旧文件查看入口已移除，运行追踪用于开发排障，不增加后台全量会话回看。

`ai-project/prompts/manifest.json` 保存活动版本和 SHA-256。Agent 主提示词、历史摘要、工具停用说明模板及模型对照提示词当前均启用 v2，v1 保留原有文本供回退。业务代码通过 `get_prompt("agent")` 等逻辑名称读取活动版本，不需要修改 `api/main.py` 中的文件路径。提示词使用进程内缓存，修改清单后重启 Python 服务生效。加载时校验所有登记版本，原地改写历史内容或越出目录的路径会失败。后续修改先测评，再新增版本文件、登记 UTF-8 文本哈希并切换活动版本，保留旧文件。用户上下文与模板渲染结果不作为静态提示词归档。

每个实际模型调用记录自己使用的提示词版本；评测 manifest 另保存活动提示词清单及源码指纹，便于复现。

## 修改前流程

```powershell
uv run --locked --extra evaluation python -m eval.prechange
# 显式真实模型测评：
uv run --locked --extra evaluation python -m eval.prechange --with-model
# 完整开发集（真实模型）：
uv run --locked --extra evaluation python -m eval.prechange --with-model --split dev
# 修改后按同一设置复测：
uv run --locked --extra evaluation python -m eval.prechange --phase after
```

入口先跑 pytest，并通过 `[测评]` 显示开始、实际通过／失败／错误／跳过数量和完成情况，默认不调用真实模型，也不等待模型测评间隔。后台“修改时模型测评”开启时，或用户明确指定 `--with-model` 时，再用真实模型执行固定业务响应测评，开始前显示实际计划题数，逐题显示进度，最后显示执行数与通过数。默认 smoke 为七个场景、七道题，dev 为42道题，不把示例“120道题”写死为成绩或计划。调用间隔默认30秒。开关在命令启动时读取，修改设置影响下次运行；开启开关本身不会启动测评。`--phase after` 仅将日志标为“改动后”，测评范围与模型设置须与修改前一致。`eval/results/checkpoints/<run>/` 继续保存测试日志、JUnit、源码指纹和 `checkpoint.json`，启用模型时另保存模型报告；测试使用本次独立临时目录。

`complete_unit_only` 与 `model_evaluation_skipped=disabled` 明确表示仅完成普通回归，不能作为模型效果成绩。此时 `eligible_for_changes=true` 表示回归可完整执行且源码未变；开启模型时仍要求全部计划用例完整执行。该标记不代表所有断言通过。已有失败作为修复基线保留，修改后按同一设置复测并比较；环境错误、服务中断、未执行模型用例或源码变化标记不完整并返回非零。源码指纹包含实现、测试、提示词与依赖声明，排除密钥、日志和结果。

该命令记录开发基线，不能拦截编辑器的任意文件写入；项目 `AGENT.md` 与 `CLAUDE.md` 明确要求修改前执行。dry-run 只校验数据集，模拟模型回归验证程序行为，二者不替代真实模型效果评测。提示词仅根据 dev 调整，test 留作冻结验证。

初始基线：228项回归通过、2项跳过；七场景真实模型测评6／7通过，`error_timeout` 有既有工具路由断言失败。第一次42条开发集运行因魔搭限流仅执行5条，保留中断报告，不作为完整开发集成绩。报告保存在本地 `eval/results/`，不能宣称已完整评测63条或验证真实业务库检索质量。
