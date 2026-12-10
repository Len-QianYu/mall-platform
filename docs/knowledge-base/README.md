# 客服知识库 PDF

`pdf/` 中的 5 份中文 PDF 可在管理端 `/admin/knowledge` 逐份导入，当前每份3页、共15页。PDF 保留可选中、可搜索的文字和嵌入中文字体，新增图片、流程图、柱状图、折线图及原生文字表格，适合当前版面、OCR、图片理解和页码引用流程。`sources/` 保存 Markdown 原文，`figures/` 保存图示 PNG，便于维护与核对。

内容按 **2026-12-07 的仓库实现**整理，当前版本为 `v2`。整理日期不是知识库发布或生效日期。新增图示解释现有规则，物流图表使用已实现的模拟时间节点；商品图片复用项目分类素材。支付有效期等可配置规则在导入前应核对实际部署，个人订单、商品价格和库存仍需实时业务查询。

| PDF | 内容 | 示例提问 |
|---|---|---|
| [01-商品选购与账号地址.pdf](pdf/01-商品选购与账号地址.pdf) | 商品筛选、实时库存、收藏、登录、邮箱、地址簿 | 一个账号最多保存多少个收货地址？ |
| [02-订单与支付.pdf](pdf/02-订单与支付.pdf) | 购买方式、订单状态、秒杀排队、支付超时、取消 | 秒杀排队中是不是已经下单成功？ |
| [03-发货与物流查询.pdf](pdf/03-发货与物流查询.pdf) | 物流入口、模拟节点、预计时间、确认收货 | 模拟签收后会自动确认收货吗？ |
| [04-退款申请与审核.pdf](pdf/04-退款申请与审核.pdf) | 申请条件、固定理由、确认卡片、撤回、审核与到账 | 退款确认卡片有效期多久？提交后就到账吗？ |
| [05-智能客服与人工工单.pdf](pdf/05-智能客服与人工工单.pdf) | 客服能力、转人工、关联订单、对话恢复、工单上限 | AI 不可用时还能联系人工吗？ |

## 导入步骤

1. 登录管理员账号，打开“知识库管理”，选择文件导入，逐份上传 `pdf/` 中的 PDF。建议标题与文件主题一致，最多50字；新文档来源自动标记为“本地文件”，无需填写。
2. 使用默认切片长度 `800`、重叠 `120`，核对原文件预览、提取文本及页码切片。
3. 确认支付方式、时限及业务规则与部署一致后，选择实际生效时间并发布。导入解析不需要 embedding；发布需要已配置可用的 embedding 服务。
4. 在商城智能客服中使用表中的示例问题检查答案和来源页码。

完整版本管理、发布与配置流程见 [知识库管理说明](../knowledge-management.md)。

## v2 新增图示

| PDF | 新增内容 |
|---|---|
| 商品选购与账号地址 | Claude、DeepSeek、GPT、Gemini 分类图片，说明图片不能替代具体商品规格 |
| 订单与支付 | 订单主流程、取消和退款分支图，订单阶段与操作对照表 |
| 发货与物流查询 | 模拟节点时间柱状图、节点与时间折线图，以及0／1／6／24／36／48小时对照表 |
| 退款申请与审核 | 包含用户确认、取消／过期、待审核与退款成功的流程图，申请状态对照表 |
| 智能客服与人工工单 | 联系人工、提交、接单、聊天和解决流程图，以及工单规则表 |

图示嵌入为 PNG，以便验证图片区域和图片理解；对照表保留为原生 PDF 文字与网格，便于验证结构化表格提取。所有图示均附文字说明。物流图表明确标记为模拟，不代表真实送达速度或完成百分比。

已导入 v1 的条目可使用“导入新版本”上传同名 v2 文件，核对第三页的图片、表格和原文区域后发布。对应图片解析配置见 [PDF 解析说明](../pdf-ingestion-design.md)。

## 内容依据

| 主题 | 仓库依据 |
|---|---|
| 商品与账号地址 | [商品导购](../product-shopping.md)、[收货地址](../shipping-addresses.md)、[项目约定](../../AGENT.md)、[收藏实现](../../api/src/main/java/com/example/api/service/implementation/ProductFavoriteServiceImpl.java) |
| 订单与支付 | [订单与物流说明](../order-tracking.md)、[订单实现](../../api/src/main/java/com/example/api/service/implementation/OrderServiceImpl.java)、[支付实现](../../api/src/main/java/com/example/api/service/implementation/PaymentServiceImpl.java)、[默认配置](../../api/src/main/resources/application.yaml) |
| 物流 | [物流说明](../order-tracking.md)、[物流状态机](../../api/src/main/java/com/example/api/service/OrderTrackingStateMachine.java) |
| 退款 | [聊天退款](../chat-refund.md)、[订单实现](../../api/src/main/java/com/example/api/service/implementation/OrderServiceImpl.java)、[退款理由](../../web/src/constants/refundReasons.ts) |
| 智能与人工客服 | [人工客服](../human-support.md)、[会话记忆](../conversation-memory.md)、[项目约定](../../AGENT.md) |

文档明确当前物流为模拟，不承诺真实配送时效；没有编造七天无理由、退换货、保修、人工服务时间或退款到账时限。文档不包含账号记录、私有配置、密钥或内部服务凭据。

## 更新 PDF

修改 `sources/` 原文和图片引用后重新生成；图示逻辑维护在 `generate_visuals.py`。生成工具使用本地字体和现有分类图片，不调用模型或 embedding。

```powershell
python docs/knowledge-base/generate_pdfs.py
```

工具使用 `PyMuPDF`，默认使用 Windows 黑体 `C:/Windows/Fonts/simhei.ttf` 并嵌入、裁剪字形；其他系统可以通过 `--font` 指定含中文字符的字体。运行命令会同时更新 `figures/` 中的图示和 `pdf/` 中的文件。也可使用项目 Python 环境运行：`ai-project/.venv/Scripts/python.exe docs/knowledge-base/generate_pdfs.py`。
