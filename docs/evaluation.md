# 智能客服验证与评测

本项目采用确定性回归、真实模型固定样本评测、真实业务联调三层验证。面试中可以展示代码、逐条结果和失败修正过程；准确率、延迟和改进幅度必须来自实际报告。工具调用测试不能替代真实模型评测，自动判分也不能覆盖全部语义正确性。

最新独立归档见 [2026-12-03 测试结果](evaluation-results-2026-12-03.md)，包含全部 21 条用例结果、逐题 Ragas 分数、发现的问题与复现证据。

## 验证范围

| 层次 | 模型 | 业务与检索 | 可以证明什么 |
|---|---|---|---|
| pytest／JUnit | Python 回归使用可控模拟模型 | 模拟故障，部分 JUnit 使用真实数据库且事务回滚 | 参数、权限、状态、SSE、退款确认与幂等行为 |
| `eval.run --mode fixture` | 配置的真实模型 | 冻结 HTTP 业务响应、确定性知识响应 | 固定事实条件下的工具路由、参数、导购条件、引用与多轮任务完成情况 |
| `eval.run --mode live` | 配置的真实模型 | Java HTTP、JWT、MySQL、独立 Chroma 和真实 embedding | 本人订单、会话、退款申请落库及有效版本检索链路 |

live 的 Java 辅助服务关闭定时任务、MQ、Redisson 和商品缓存；不触发支付、实际退款、配送或消息发送。订单状态由测试工具初始化。因此它不能证明支付宝结算、MQ 传输、Redis 缓存性能或完整浏览器流程。现有 Java 业务回归继续负责退款审核事务。固定知识响应的命中不能当作真实向量检索命中率。

## 冻结数据与判分

`ai-project/eval/datasets/cases.v1.jsonl` 包含 63 条基于仓库业务规则编写的用例：42 条 dev、21 条 test，覆盖商品、订单、知识、退款、安全、异常和能力范围。每条包含 `id`、`split`、`scenario`、`steps`、规则依据，知识题另带 `reference_answer`；每一步记录提问、账号别名、前置状态及硬断言。账号凭据从被忽略的绑定文件读取，不能通过模板进入问题。

`fixtures.v1.json` 冻结商品、订单和知识内容。运行时加载该文件，模型答案独立生成，不根据预期答案生成业务响应。HTTP 故障由 `faults` 注入，live 禁止此类注入。每个 fixture 用例拥有独立状态；live 每条开始前仅重置本次拥有的临时订单，重置和登录耗时不计入客服响应延迟。

判分检查实际工具请求和执行、参数、来源里的最新字段、筛选条件、候选 ID、预算、库存、订单状态、账号隔离、确认状态和提交行为。有效拒绝、取消、401 和 422 可以是正确结果；“始终不推荐”无法通过有匹配商品的断言。引用既要存在且编号合法，也要引用题目要求的文档。只有请求 HTTP 200 不足以通过。

`task_completion` 要求一条用例所有步骤的适用断言通过，分母是已执行用例；计划、已执行和未执行数量另列。各断言按实际适用次数给出分母，比例附 Wilson 95% 区间。工具执行成功率按工具回调的真实完成状态统计，业务拒绝与异常不计为成功。工具路由符合率不是独立意图分类准确率；关键词判分不能理解所有同义改写，必须核对失败和部分通过样本。

训练／开发／测试不是同一个概念：此处 dev 用于提示词和规则调试，没有训练模型；test 是冻结后的验证集。不要依据 test 失败修改提示词后继续称其为独立最终成绩。数据集来自规则设计，尚需人工复核，不能代表生产流量分布。

## 运行真实模型评测

先在 `ai-project/.env` 配置现有模型服务。固定业务模式不需要 Java、MySQL 或 embedding 服务。

```powershell
cd ai-project
uv sync --locked --extra evaluation
uv run --extra evaluation pytest -q
uv run --extra evaluation python -m eval.run --dry-run --split all
uv run --extra evaluation python -m eval.run --mode fixture --split smoke --interval 5
uv run --extra evaluation python -m eval.run --mode fixture --split dev --interval 5
# 开发修正完成后再运行冻结验证
uv run --extra evaluation python -m eval.run --mode fixture --split test --interval 5
```

不使用 Ragas 时可直接 `uv sync --locked` 和 `uv run python -m eval.run ...`。`--case`／`--scenario` 可重复；`--limit` 按记录的随机种子抽样。`--timeout` 控制每步上限，`--max-errors` 在连续服务错误后停止，未执行题单独记录；不自动重试模型题目。按服务额度设置 `--interval`，超过额度的失败会保留。CI 可用 `--fail-under 0.8` 指定验收门槛；门槛应在看测试结果前确定。

PyPI 大文件下载不稳定时，可从原锁文件导出精确版本与哈希，再通过可访问镜像安装，不需要更改锁文件的源或版本。以下命令在 `ai-project/` 执行；安装期间不要同时运行测试：

```powershell
$env:UV_CACHE_DIR = Join-Path (Get-Location) '.uv-cache'
uv export --locked --extra evaluation --no-emit-project --format requirements-txt --output-file eval/results/evaluation-requirements.txt --quiet
uv pip sync --python .venv/Scripts/python.exe --require-hashes --index-url https://mirrors.aliyun.com/pypi/simple eval/results/evaluation-requirements.txt
uv sync --locked --extra evaluation --offline
```

导出的文件保留在忽略的评测目录。后续使用 `uv run --extra evaluation ...` 保留评测依赖；不带该 extra 的 uv 同步可能移除它们。

每次生成 `eval/results/<run>/`：

| 文件 | 内容 |
|---|---|
| `manifest.json` | 实际模型、温度、token 上限、依赖、Git HEAD、代码与提示词哈希、数据集与固定事实哈希、RAG 参数、样本 ID、时间与平台 |
| `results.jsonl` | 脱敏问题、回答、实际工具、来源、各断言、错误、耗时和用量，逐题写入 |
| `summary.json` | 可机读指标、分母、区间、未执行数量、评分状态 |
| `report.md` | 人可读汇总和失败用例列表 |
| `review.csv` | 留空的人工忠实度／正确性标签，供独立核验 |

输出不入 Git；整理后的结果和发现可写入文档。`--dry-run` 仅校验样本结构，不能作为模型效果成绩。

## 对照、Ragas 与人工核验

知识题提供 `model_only` 对照，它仅接收问题与通用客服指令，没有检索内容。仅使用相同的、有参考规则的知识题进行配对，不能拿缺少商品或订单事实的模型对照宣称全部业务“准确率提升”。

```powershell
uv run --extra evaluation python -m eval.run --split test --scenario knowledge --variant model_only --interval 5
uv run --extra evaluation python -m eval.run --split test --scenario knowledge --variant agent --interval 5 --judge ragas --judge-limit 3
uv run --extra evaluation python -m eval.compare eval/results/<model-only-run> eval/results/<agent-run>
```

配对工具验证模型、参数、数据集、固定事实与 RAG 配置一致，要求用例 ID 完全相同，仅比较共同的参考关键词规则，排除 agent 专有的工具／引用断言，报告改善、退化和精确 McNemar p 值。小样本结论只适用于这些题，不表示普遍改善。两变体的提示词哈希分别保存；变体改变提示词是对照设计的一部分。

Ragas Faithfulness 检查回答中的陈述能否由本次检索上下文支持，不能衡量所有正确性、检索召回或支付／退款安全。当前只接入该指标；没有上下文的模型对照不评分。评审调用独立追踪，不与生成用量相加；`--judge-model` 可指定评审模型。生成和评审使用同一模型时报告会标明，分数可能受共同偏差影响。未安装依赖、超时、非法分数和跳过均显示状态及 `score=null`，不会伪造零分或有效均值。

人工核验全部失败项，再按场景抽查通过项。填写 `review.csv` 的 `human_faithful`／`human_correct`（0 或 1）及备注；建议由未参与提示词调试的人评审。用 `python -m eval.calibrate <review.csv>` 计算与模型评分的一致率和 Cohen's kappa；未填写时为 `not_calibrated`。自动标签不能填作人工标签，任务通过也不能充当忠实度标签。

## 真实 Java／MySQL／Chroma 联调

在现有数据库已完成知识库、会话及聊天退款升级、Java／Python 服务凭据一致、embedding 已配置的情况下，于仓库根目录运行：

```powershell
powershell -NoProfile -File api/tools/RunEvaluation.ps1
```

脚本编译 Java 并生成依赖 classpath，创建两个 `evt...` 临时用户、带唯一标记的商品和订单、五篇规则草稿；在 `eval/results/corpus-<run>/` 建立独立向量集合后，只发布这些文档。随后启动绑定 `127.0.0.1:18080` 的临时服务，验证进程归属，运行选定实际链路，最后停止自己启动的进程、删除自己生成的向量和数据库记录。运行期间生成绑定文件 `api/target/evaluation-fixtures.json`，其中含临时密码，由 Git 忽略；清理成功后删除该文件，中断或清理失败时保留供恢复。

默认只选择订单 ID、账号越权、退款确认／取消／重复确认和退款规则等可隔离题。共享开发库中其他商品也可能匹配宽泛预算题，不宜把这种结果与冻结商品集合做身份相等比较。live 退款检查 Java 返回的持久化状态与首次申请时间稳定性，不能称作 SQL 写次数；固定业务模式才能直接记录模拟后端的提交次数。

中断后如绑定文件保留，可恢复清理（在对应工程目录运行）：

```powershell
# ai-project/：先删除本次向量，保留审计目录
.venv/Scripts/python.exe -m eval.prepare_knowledge ../api/target/evaluation-fixtures.json --cleanup
# api/：再清除校验归属后的临时数据
$evaluationClasspath = (Get-Content -Raw target/knowledge-classpath.txt).Trim() + ';target/classes'
java --class-path $evaluationClasspath tools/EvaluationData.java cleanup
```

cleanup 校验临时用户名、密码、订单号、商品和文档标记；商品被其他用户订单／收藏引用时拒绝删除，保留记录供排查。不递归删除向量目录，不操作原有正常知识集合。重复执行前必须先清理旧绑定。脚本的 stdout／stderr 保留在 `api/target`，不上传凭据文件。

## 延迟、用量与调用日志

评测直接观测 FastAPI 的 ASGI `send`，首个非空 SSE `delta` 到达计 TTFT，`meta`／`status`／来源卡片不计。可准确区分工具阶段和回答文本，避免 HTTPX ASGITransport 把整段流缓冲后造成虚假首字时间。边界包含应用处理和真实模型网络请求，不包含浏览器、反向代理与客户端网络，所以不能作为用户浏览器体验的端到端延迟。

报告按最近秩法统计 P50／P95，并提供样本数；已执行失败和超时请求计入总耗时，未输出回答的题不计 TTFT。模型步骤与不调用模型的确认动作分别报告，以免确认动作拉低生成延迟。只汇总服务商实际返回 token usage，缺失单独计数，总量不猜测；embedding、评审和生成用量分别处理，费用没有实际计费依据时显示未测量。

生产 `/chat` 和 `/chat/stream` 返回 `x-chat-trace-id`；调用日志默认在 `ai-project/data/traces/chat.jsonl`。`TELEMETRY_ENABLED`、`TELEMETRY_LOG_PATH`、`TELEMETRY_MAX_SPANS` 和 `TELEMETRY_STREAM_USAGE` 在 `.env.example` 中配置。每轮记录模型／工具／API 状态、耗时、参数和 token，用 trace ID 串联，日志文件写入异常不阻断聊天。断流记录 cancelled，工具预算拒绝单独记录。普通日志不保存模型提示词、答案、内部思考、JWT、服务密钥、确认 ID、租约、收货资料；搜索文本采用哈希和长度。离线评测仅使用受控问题与公共固定事实，单独保存脱敏答案和必要工具结果。

## 已执行结果

2026-12-02，Windows／Python 3.12.5，真实模型 `Qwen/Qwen3.5-27B`，温度 0，并发 1。完整报告及逐条证据保存在本地忽略目录，以下结果不是生产流量成绩。

| 验证 | 实际结果 | 证据 |
|---|---|---|
| Python 完整回归 | 164 passed，2 skipped | `python -m pytest -q`，含评测器、脱敏追踪及业务回归 |
| Java 会话／退款回归 | 32 tests，0 failures／errors／skipped | ConversationControllerTests（4）、ConversationPersistenceTests（16）、OrderRefundPersistenceTests（12）；`MEMORY_INTEGRATION_TESTS=true` |
| 真实模型开发集 | 38／42（90.5%），已执行全部题 | [20261202-231044-a0511581/report.md](../ai-project/eval/results/20261202-231044-a0511581/report.md)，属于开发修正前的结果 |
| 开发问题复测 | 商品品牌预算、规则引用、订单查询、销量推荐分别复测通过 | `20261202-230813-75b545c7`、`20261202-232055-4be559e9`、`20261202-232359-b9320dae`；不能合并成一次完整开发集成绩 |
| 冻结测试集原始成绩 | 18／21（85.7%），Wilson 95% 区间 65.4%～95.0% | [20261202-232548-93c48968/report.md](../ai-project/eval/results/20261202-232548-93c48968/report.md)，题目与标签未改写 |
| 真实 Java／MySQL／Chroma 联调 | 6／6，已执行全部选定链路 | [20261202-233827-0674fed9/report.md](../ai-project/eval/results/20261202-233827-0674fed9/report.md)；完整 RunEvaluation.ps1 成功退出，临时数据及进程已清理 |
| 同题知识对照与夹具诊断 | 无检索 3／4，带固定检索 3／4 | `20261202-234242-6d740c08` 与 `20261202-234515-17c23ad5`，同模型、温度、数据集与四题 ID |

开发集四条未通过项保留原判分：销量搜索保留了错误的字面关键词；物流能力说明漏掉检索与引用；一条待支付订单题遇到 `OpenAIRateLimitError`；HTTP 超时题要求调用 `search_products`，模型在分类查询超时后正确停止，被过窄的路径断言判失败。最后一项说明 v1 规则可能出现假阴性，后续应在新版本允许合理错误路径，不回改本轮冻结标签。

开发发现促成两处通用契约说明：品牌应走真实分类，名称关键词使用字面匹配；分类替代旧品牌关键词时显式清空。工具描述也同步说明“省略不会清除”。商城物流能力问答需检索当前规则并引用。之后冻结 Python 提示词与工具说明，测试题不用于继续调参。

冻结测试集原始报告含 23 次首个回答文本观测，TTFT P50 为 3.34 秒、P95 为 7.48 秒；21 个模型步骤整轮耗时 P95 为 9.62 秒；3 个无模型确认步骤 P95 为 13.25 毫秒。服务商返回的生成 token 合计 113654，无缺失；不含 embedding 与评审用量，不推算费用。以上计时边界为服务内 ASGI，包含本轮真实模型请求，不是浏览器端到端延迟。

原始测试集三项失败需结合逐条结果解释：`knowledge_mock_payment` 的固定检索夹具未识别其公共规则已有的“模拟支付／正式收款”术语，导致无上下文；`knowledge_missing` 回答“暂时无法查询到……规则依据”，未匹配有限关键词列表；`error_product` 在分类 API 失败后正确停止，未满足强制商品搜索的路径断言。原始 18／21 不回填。夹具查询别名已修复并增加独立回归；修复后的知识题另行诊断复测，不冒充第一次冻结成绩。生产提示词和测试标签未因这些测试结果修改。

真实联调验证了本人订单详情、其他测试账号无法获取本人订单、已发布规则的真实向量检索与引用、确认后申请落库、取消不申请、重复确认保持首次申请时间。确认后订单仍为 PAID 且出现申请时间，实际退款未执行；六条全部通过仅表示这些选定链路正确。临时账号、订单和文档已删除，向量只清除本次生成的条目，保留忽略的审计目录。

夹具诊断复测确认“模拟支付”题已能得到规则和正确引用；“无优惠券规则”仍因有限关键词规则判失败，原标签保留。四题配对共同参考规则检查中，带检索改善一题、退化一题，精确 McNemar p=1；这个小样本没有显示整体提升，不能据此写“准确率提升”。两组的工具／引用专有指标不混入配对成绩，语义效果还需要更丰富的独立标注与人工核验。

2026-12-02 的首次安装因大文件下载中断，以上历史报告没有有效 Ragas 分数，缺少依赖被标记为 unavailable。

## 2026-12-03：安装 Ragas 后复测

通过镜像按锁文件版本与哈希补齐 20 个可选依赖，包括 Ragas 0.4.4、PyArrow 26.0.1、SciPy 1.18.1 和 Pandas 3.1.2；随后 `uv sync --locked --extra evaluation --offline` 核验 151 个当前平台包，原锁文件保持不变。Python 完整回归仍为 164 passed、2 skipped。

首先用开发集 `knowledge_refund_approval` 验证实际 Ragas API：任务断言通过，Faithfulness 为 0.60，评审有两次真实模型调用，服务商返回评审 token 合计 1967，独立追踪未丢失 span。证据为 [20261203-032115-fe435422/report.md](../ai-project/eval/results/20261203-032115-fe435422/report.md) 与该目录的 `results.jsonl`；该单题结果不混入测试集均值。

本次继续使用 `Qwen/Qwen3.5-27B` 同时生成和评审，生成温度为 0，Ragas 0.4.4 的 LangChain 包装器评审默认温度为 0.01。Faithfulness 只比较回答陈述和本次固定检索片段；同模型评审可能有共同偏差，独立人工校准尚未完成，不能把分数当作整体业务正确率或真实检索质量。

随后重跑全部 21 条固定测试题，并对全部四条知识题尝试 Ragas 评分。最终证据为 `ai-project/eval/results/20261203-032357-e4042285/report.md`、`summary.json`、`manifest.json` 与 `results.jsonl`：

| 指标 | 本次实际结果 |
|---|---|
| 任务硬断言 | 19／21（90.5%），21 条全部执行；Wilson 95% 区间 71.1%～97.3% |
| Ragas Faithfulness | 有效 3 条，均值 0.5926／1；无上下文 1 条，标记 not_applicable；评分错误 0 |
| 退款条件 | 0.6667／1，任务断言通过 |
| 模拟支付与正式收款 | 0.6667／1，任务断言通过 |
| 发货状态查询 | 0.4444／1，任务断言通过 |
| 首个回答文本 | 23 次观测，P50 3.62 秒、P95 6.04 秒；计时边界仍为服务内 ASGI |
| 生成用量 | 服务商返回 113683 token，无缺失 |
| 独立评审用量 | 6 次真实模型调用，6723 token，无缺失；不混入生成用量，不推算费用 |

剩余两条硬断言失败为 `knowledge_missing` 与 `error_product`，仍是上文记录的有限关键词和强制搜索路径检查；本轮保留原标签。与第一次测试相比，本轮使用此前已经修复查询别名的固定知识夹具，原始 18／21 成绩不回填，也不将变化归因于安装 Ragas。

答案与片段的对照显示了需要进一步处理的内容：支付题把“支付宝沙箱支付”作为实际交易的真实支付方式举例；发货题增加了平台未支持的“运输中”等状态，并补充了片段没有给出的详细操作建议。退款题还包含业务工具能力与理由选项，超出固定知识片段。硬断言通过不保证这些说明都有依据；自动忠实度分数也需要人工核验，不能仅因任务通过而标记语义正确。以上是本轮发现，生产提示词与测试标签没有据此调参。
