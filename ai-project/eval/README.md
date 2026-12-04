# 客服评测

完整方法、指标定义、联调范围和复现步骤见 [docs/evaluation.md](../../docs/evaluation.md)。

最新实测数据已归档为 [2026-12-03 测试结果](../../docs/evaluation-results-2026-12-03.md)，包含任务通过率、逐题 Ragas 评分、失败分析与复现信息。

在 `ai-project/` 运行：

```powershell
uv sync --locked --extra evaluation
uv run --extra evaluation pytest -q
uv run --extra evaluation python -m eval.run --dry-run --split all
uv run --extra evaluation python -m eval.run --mode fixture --split dev --interval 5
uv run --extra evaluation python -m eval.run --mode fixture --split test --interval 5
```

`fixture` 使用真实模型与冻结业务响应，`live` 使用临时 Java 服务和真实 MySQL／Chroma。`pytest` 的模拟模型仅验证程序行为。结果输出到被 Git 忽略的 `results/<run>/`；`report.md`、`manifest.json`、`summary.json`、`results.jsonl` 和空白人工核验 `review.csv` 一起保存。

模型路由新增后，评测默认 `--provider modelscope` 固定千问；`--provider auto` 使用生产 DeepSeek／千问保底，并在 manifest 保存当前模型快照。两种模式的结果分开比较，详见 [模型保底](../../docs/model-fallback.md)。

数据集 v1 有 63 条用例（42 dev／21 test），每条可以包含多轮步骤。仅根据 dev 修正提示词；test 保持冻结。Ragas 是可选的第二层证据，缺少依赖、上下文或评分失败均不会填零。
