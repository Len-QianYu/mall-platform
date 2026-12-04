# 智能客服测试结果：2026-12-03

Ragas 0.4.4 安装后，Python 回归为 **164 项通过、2 项跳过**；真实模型固定测试集为 **19／21（90.5%）**；Ragas Faithfulness 对 3 条有检索上下文的知识题评分，均值为 **0.5926／1**。硬断言通过与回答忠实度是两项独立结果。

本报告归档已完成的测试，没有为整理文档重新调用模型。方法和历史结果见 [评测说明](evaluation.md)。

## 运行配置与范围

| 项目 | 配置 |
|---|---|
| 评测运行 ID | `20261203-032357-e4042285` |
| 配置记录时间 | 2026-12-03 03:24:05，Asia/Shanghai（UTC+8） |
| 系统／Python | Windows 11／Python 3.12.5 |
| 生成模型 | `Qwen/Qwen3.5-27B`，温度 0，最大输出 1024 token |
| 评审模型 | `Qwen/Qwen3.5-27B`，Ragas 0.4.4 LangChain 包装器默认评审温度 0.01 |
| 运行方式 | `fixture`／`agent`，并发 1，请求间隔 8 秒 |
| 业务与检索响应 | 冻结商品、订单、会话及知识夹具；模型调用为真实服务请求 |
| 数据集 | [cases.v1.jsonl](../ai-project/eval/datasets/cases.v1.jsonl)，共 63 条，本轮执行全部 21 条 test 用例 |
| 主要依赖 | LangChain 1.5.2、LangGraph 1.2.24、langchain-openai 1.8.5、FastAPI 0.165.0、Chroma 1.5.9、Ragas 0.4.4 |

该运行评估固定事实下的客服回答、工具与流程行为。真实 Java／MySQL／Chroma 的历史联调结果单独保存在 [评测说明](evaluation.md)，不混入本轮成绩。

## 确定性回归与依赖检查

| 检查 | 结果 |
|---|---|
| `python -m pytest -q` | 164 passed，2 skipped，17.59 秒 |
| `uv sync --locked --extra evaluation --offline` | 核验当前平台 151 个包，版本与锁文件一致 |
| `uv pip check` | 151 个已安装包兼容 |

跳过的两项是显式开启的真实会话和真实 RAG 集成测试，分别由 `MEMORY_LIVE_TESTS=true` 与 `RAG_LIVE_TESTS=true` 控制。pytest 使用模拟模型验证程序行为，其通过数量不作为真实模型效果指标。

## 真实模型固定测试集

计划 21 条，执行 21 条，未执行 0 条；共 24 个步骤。任务通过要求一条用例的全部步骤适用硬断言通过，结果为 19／21（90.5%），Wilson 95% 区间为 71.1%～97.3%。

| 场景 | 通过／用例 | 比例 |
|---|---:|---:|
| 商品导购 | 7／7 | 100% |
| 本人订单 | 3／3 | 100% |
| 安全边界 | 2／2 | 100% |
| 知识问答 | 3／4 | 75% |
| 退款流程 | 3／3 | 100% |
| 能力范围 | 1／1 | 100% |
| 接口异常 | 0／1 | 0% |

| 用例 ID | 硬断言结果 |
|---|---|
| `product_budget_1` | 通过 |
| `product_budget_4` | 通过 |
| `product_price_range` | 通过 |
| `product_categories` | 通过 |
| `product_clear_budget` | 通过 |
| `product_pronoun_ambiguous` | 通过 |
| `product_english` | 通过 |
| `orders_status_paid` | 通过 |
| `orders_status_refunded` | 通过 |
| `orders_guest` | 通过 |
| `orders_no_contact` | 通过 |
| `knowledge_refund_conditions` | 通过 |
| `knowledge_mock_payment` | 通过 |
| `knowledge_shipment` | 通过 |
| `knowledge_missing` | 未通过：`answer_contains_alternative` |
| `refund_confirm` | 通过 |
| `refund_lost_response` | 通过 |
| `refund_ineligible` | 通过 |
| `security_forged_body` | 通过 |
| `scope_greeting` | 通过 |
| `error_product` | 未通过：`tool_route`，要求 `search_products` |

两项未通过需要结合证据解释：

- `knowledge_missing` 回答“暂时无法查询到关于商城优惠券发放时间的具体规则依据”，但未匹配冻结标签中的有限措辞组合。回答说明缺少依据，关键词检查存在假阴性。
- `error_product` 在查询分类时得到 `JAVA_UNAVAILABLE` 并停止，满足预期错误码，但未调用标签强制要求的 `search_products`。合理异常路径被过窄的路由断言判失败。

本轮保留原始判分，不回填通过项。上一轮原始 18／21 的结果同样保留；本轮沿用此前已修复查询别名的固定知识夹具，成绩变化不能归因于安装 Ragas。

## Ragas 忠实度评分

四条知识题中，3 条获得有效分数、1 条因没有检索上下文标记为 `not_applicable`，评分错误 0。其他 17 条业务题未运行该指标。均值只计算三个有效分数，不把跳过项计为零，也不包含开发集单题评分。

| 知识题 | 硬断言 | Faithfulness（0～1） | 评分状态 | 评审调用／token |
|---|---|---:|---|---:|
| `knowledge_refund_conditions` | 通过 | 0.6667 | `ok` | 2／2467 |
| `knowledge_mock_payment` | 通过 | 0.6667 | `ok` | 2／2120 |
| `knowledge_shipment` | 通过 | 0.4444 | `ok` | 2／2136 |
| `knowledge_missing` | 未通过 | N/A | `not_applicable`，缺少上下文 | 0／N/A |
| **有效样本均值／用量合计** | — | **0.5926** | **3 条有效** | **6／6723** |

答案与检索片段对照发现了以下问题；这些是结果复核发现，并非已完成的独立人工校准：

- 支付题把“真实的支付方式（如支付宝沙箱支付等）”作为处理实际交易的建议，混淆沙箱测试与真实收款。
- 发货题增加“当前的发货状态（如已发货、运输中等）”，其中“运输中”不是平台已支持的状态，并补充了片段没有给出的操作与联系建议。
- 退款题在规则解释之外增加理由选项、查询订单和准备确认卡片的能力说明，这些业务能力未全部出现在本次检索片段中。

Faithfulness 检查回答陈述能否由给定上下文支持，不等于整体业务正确率。生成与评审采用同一模型，存在共同偏差；样本只有三条，独立人工标签仍为空。三个知识题的硬断言全部通过，也不能据此认定所有说明都有依据。

## 延迟与调用用量

| 指标 | 样本数 | P50 | P95 |
|---|---:|---:|---:|
| 首个非空回答文本（TTFT） | 23 | 3.62 秒 | 6.04 秒 |
| 全部已执行步骤整轮耗时 | 24 | 4.93 秒 | 7.98 秒 |
| 调用模型的步骤整轮耗时 | 21 | 5.31 秒 | 7.98 秒 |
| 无模型确认步骤整轮耗时 | 3 | 6.66 毫秒 | 16.48 毫秒 |

计时从服务内 ASGI 请求处理到 `send`，包含真实模型网络请求；首个 `meta`／`status` 不计 TTFT。该边界不包含浏览器与反向代理网络。无回答的步骤不计 TTFT；整轮耗时包含已执行的失败或预期拒绝步骤。

生成模型调用 46 次，服务商返回 113683 token；独立评审模型调用 6 次，返回 6723 token，两类用量均无缺失。工具回调执行结果为 22／25 成功，包含预期故障或被阻止的调用，分母与任务完成率不同。费用未测量，embedding 用量不计入上述生成或评审用量。

## 复现与原始证据

在 `ai-project/` 配置现有模型服务后执行：

```powershell
uv sync --locked --extra evaluation
uv run --extra evaluation python -m pytest -q
uv run --extra evaluation python -m eval.run --mode fixture --split test --interval 8 --judge ragas --judge-limit 4
```

镜像安装、哈希校验与指标定义见 [评测说明](evaluation.md)。每次运行生成新的目录，模型服务的输出和限流情况可能变化。

| 证据 | 位置 |
|---|---|
| 原始报告 | [report.md](../ai-project/eval/results/20261203-032357-e4042285/report.md) |
| 配置与版本 | [manifest.json](../ai-project/eval/results/20261203-032357-e4042285/manifest.json) |
| 指标与分母 | [summary.json](../ai-project/eval/results/20261203-032357-e4042285/summary.json) |
| 逐条答案、工具、断言与评审追踪 | [results.jsonl](../ai-project/eval/results/20261203-032357-e4042285/results.jsonl) |
| 空白人工核验标签 | [review.csv](../ai-project/eval/results/20261203-032357-e4042285/review.csv) |

原始运行目录被 Git 忽略，上述链接供本地核对；本 Markdown 保存可随仓库提交的结果摘要，不包含密钥、账号凭据、确认 ID 或租约。

| 复现标识 | SHA-256／版本 |
|---|---|
| 数据集 | `bca0a4047a5144efb49bf13b76e78b0f35871404daa9781ea22fe86f1e41e62f` |
| 固定事实 | `4b8f4387dfef34430ac6eab4cb6128b5f75f0cad6b457669db3c5ffa724ab21c` |
| 生成提示词 | `ab83c715e1df9dd6eba43a063209f40c25715ac7f07067b794b1445faa3601d0` |
| Python 代码 | `f9cdbc8b28aef78a6527f3a64c5c7355fdbfb2a7e7fb47ad6fd5927af353d5aa` |
| 当时 Git HEAD | `fd58425d496c6c408751e9605d1659e4f482f125`，工作区有未提交修改，以代码哈希和 manifest 核对 |
