# 智能客服模型保底与后台状态

客服 Agent 默认优先使用 DeepSeek，未配置、余额不足、限流、认证失败、连接失败、超时或回复未完成时，自动使用现有魔搭千问。后台新增 **模型状态** 页面 `/admin/models`，管理员和超级管理员可查看当前路由、最近成功模型、失败原因、保底次数与重试时间。

## 配置

在被 Git 忽略的 `ai-project/.env` 增加以下配置，现有 `MODELSCOPE_*` 保留为保底：

```dotenv
DEEPSEEK_ENABLED=true
DEEPSEEK_API_KEY=
DEEPSEEK_BASE_URL=https://api.deepseek.com
DEEPSEEK_MODEL=deepseek-chat
DEEPSEEK_TIMEOUT_SECONDS=12
DEEPSEEK_MAX_TOKENS=1024
DEEPSEEK_TEMPERATURE=0.7
MODEL_FALLBACK_COOLDOWN_SECONDS=60
```

将自己的密钥填入 `DEEPSEEK_API_KEY` 后重启 Python。即使尚未充值，DeepSeek 返回 HTTP 402 时也会自动切换千问。没有密钥时直接使用千问，后台显示“未配置”；显式关闭 `DEEPSEEK_ENABLED` 时显示“未启用”，不会发送主模型请求。当前本地没有 DeepSeek 密钥，已经通过真实千问调用验证该保底路径。

后台状态复用 Java 与 Python 已有的 `KNOWLEDGE_SERVICE_TOKEN`，无需新增凭据。需要单独隔离时，在两端 `.env` 配置相同的 `MODEL_STATUS_SERVICE_TOKEN`；空白值继续复用知识服务凭据。Java 的配置为：

```dotenv
MODEL_STATUS_PYTHON_BASE_URL=http://127.0.0.1:8000
MODEL_STATUS_SERVICE_TOKEN=
MODEL_STATUS_TIMEOUT=5s
```

默认 Python 地址沿用知识服务地址，状态请求超时为 5 秒。Java 新增配置与元数据后需重新启动后端；前端重新启动或构建后，进入 **管理端 → 模型状态**，可点击刷新查看最新状态。页面只展示配置是否存在，不读取或显示密钥值。

## 切换行为

保底由 LangChain `AgentMiddleware.awrap_model_call` 在单次模型调用内完成，保留当前消息、工具结果及查询次数。主模型失败后不重新从用户消息启动整个 Agent，已完成的业务工具步骤不因恢复而重跑。退款确认和提交继续由程序调用 Java 处理，不依赖主备模型决定授权。

每次主模型调用最多等待配置的 12 秒，并根据当前轮次剩余时间缩短等待，为保底留出时间；原有整轮 60 秒总超时继续生效。每次失败仅尝试一次保底，两个模型都失败则返回原有受控错误，避免无限重试。主模型失败后默认冷却 60 秒；冷却期间直接使用千问，到期允许一条请求探测恢复，其他并发请求继续保底。恢复成功后重新优先使用 DeepSeek。

流式主模型已经输出部分文字后失败，会通过与文字相同的有序 LangGraph 流发出恢复事件。前端收到 `reset` 后清除本条未完成回复，再接收千问的新文字；已完成的商品、订单和知识卡片保留。服务端也清除未完成文字，使最终持久化回复与页面一致。用户停止生成或连接断开时取消模型调用，不触发备用请求。

长会话摘要沿用同一路由和保底机制，并保留摘要自己的 token 与时间预算。DeepSeek 适配器使用其 `max_tokens` 参数，避免新版 OpenAI 适配器将参数改名为 `max_completion_tokens` 造成兼容问题。

## 后台状态接口

| 接口 | 权限与用途 |
|---|---|
| `GET /admin/ai/models/status` | Java JWT 鉴权，仅 `admin`／`super_admin` 可读 |
| `GET /internal/models/status` | Python 内部接口，校验 `X-Model-Status-Token`，由 Java 调用 |

Java 只转发 `ModelStatus` DTO 白名单字段，不转发上游的未知密钥、URL或会话内容。Python 不可用、凭据不匹配或响应格式错误时，后台显示受控的 503 错误；页面清除旧快照，避免显示过期的模型状态。

状态来自实际调用，不在打开页面时查询余额或调用模型进行付费探测。“当前路由模型”表示下一次调用的选择，“最近成功使用”反映最近完成的请求；“最近调用成功”表示模型响应完成，不代表所有回答语义正确。调用次数包含取消或尚未完成的请求，取消不计为提供商失败。所有计数、最近十次切换与冷却状态属于当前 Python 进程，重启后重置；多进程部署时应接入共享状态后再作为全局统计使用。

调用日志保留模型尝试的 `provider`／`model`、耗时、状态和实际 token，用于区分主模型失败与保底成功。日志不保存模型提示词、回答、API 密钥、JWT 或确认凭据。

## 验证与复现

确定性回归覆盖：HTTP 402／429／401／500、超时、空回复、非法 JSON、流中断与缺少结束标志、冷却与并发恢复、停止生成、长历史摘要、退款卡片只准备一次，以及未配置和显式停用的不同状态。Java 测试验证管理员权限、服务令牌回退、字段白名单和受控错误；前端测试验证文本替换、来源卡片保留、后台刷新、失败时清除旧状态及英文显示。这些模拟用例验证恢复逻辑，不作为真实 DeepSeek 效果或额度状态的证据。

在各工程目录执行：

```powershell
# ai-project/
.venv/Scripts/python.exe -m pytest -q
.venv/Scripts/python.exe -m eval.run --mode fixture --split dev --case product_budget_2 --provider auto --interval 2

# api/
./mvnw.cmd '-Dtest=AdminModelStatusControllerTests,ModelStatusServiceTests' test

# web/
npm run test:unit -- --run src/__tests__/ModelStatusView.spec.ts src/__tests__/ChatRequests.spec.ts src/__tests__/CustomerChat.spec.ts
npm run build
```

真实模型检查已完成：运行 `20261203-042802-f89d4d61` 中，DeepSeek 未配置，千问实际调用三次且全部成功，商品预算用例通过，状态快照为 `activeProvider=modelscope`、`fallbackReason=NOT_CONFIGURED`。证据在本地忽略的 `ai-project/eval/results/20261203-042802-f89d4d61/report.md` 与 `manifest.json`。由于没有 DeepSeek 密钥，本次没有实际请求 DeepSeek，也不宣称已验证其余额或充值后的可用性。

常规评测默认 `--provider modelscope`，固定千问以保持与既有报告可比；使用 `--provider auto` 才验证生产主备路由，manifest 会保存路由配置及模型状态快照。两种模式的结果应分别报告。

### 本次检查结果（2026-12-03）

| 检查 | 结果 |
|---|---|
| Python 完整回归 | 180 passed，2 skipped，包含提供商失败与恢复、摘要保底和退款流程回归 |
| Java 状态接口及服务测试 | 6 tests，0 failures／errors／skipped |
| 前端模型状态及聊天回归 | 3 个文件、61 tests passed |
| 前端构建与类型检查 | `npm run build`、`npm run type-check` 通过 |
| 真实千问自动路由检查 | 商品预算用例通过；千问 3 次调用均成功，DeepSeek 未配置而未发送请求 |

上述检查不包含真实 DeepSeek 额度或付费调用验证；余额不足、认证失败与其他提供商故障由可控 HTTP 响应验证。
