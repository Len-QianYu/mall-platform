# 客服评测

完整方法、指标定义、联调范围和复现步骤见 [docs/evaluation.md](../../docs/evaluation.md)。

每批修改前先运行 `uv run --locked --extra evaluation python -m eval.prechange`，默认只跑确定性回归，不调用真实模型。后台“修改时模型测评”开启时才增加七场景测评；显式模型评测用 `--with-model`，完整开发集用 `--with-model --split dev`。检查点在 `results/checkpoints/`，`complete_unit_only` 明确表示未做模型效果评测；已有失败保留作基线，服务中断不作为完整模型结果。见 [可观测性与修改前流程](../../docs/observability.md)。

最新实测数据已归档为 [2026-12-03 测试结果](../../docs/evaluation-results-2026-12-03.md)，包含任务通过率、逐题 Ragas 评分、失败分析与复现信息。

在 `ai-project/` 运行：

```powershell
uv sync --locked --extra evaluation
uv run --extra evaluation pytest -q
uv run --extra evaluation python -m eval.run --dry-run --split all
uv run --extra evaluation python -m eval.run --mode fixture --split dev --interval 5
uv run --extra evaluation python -m eval.run --mode fixture --split test --interval 5
```

`fixture` 使用真实模型与冻结业务响应，`live` 使用临时 Java 服务和真实 MySQL／Chroma。`pytest` 的模拟模型仅验证程序行为。终端通过 `[测评]` 显示实际计划题数、逐题进度与完成情况；`eval.prechange` 默认标为“改动前”，加 `--phase after` 标为“改动后”。结果输出到被 Git 忽略的 `results/<run>/`；`report.md`、`manifest.json`、`summary.json`、`results.jsonl` 和空白人工核验 `review.csv` 一起保存，独立于不再写文件的客服运行追踪。

模型路由新增后，评测默认 `--provider modelscope` 固定千问；`--provider auto` 使用生产 DeepSeek／千问保底，并在 manifest 保存当前模型快照。两种模式的结果分开比较，详见 [模型保底](../../docs/model-fallback.md)。

数据集 v1 有 63 条用例（42 dev／21 test），每条可以包含多轮步骤。仅根据 dev 修正提示词；test 保持冻结。Ragas 是可选的第二层证据，缺少依赖、上下文或评分失败均不会填零。
