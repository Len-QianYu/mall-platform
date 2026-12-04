# 多轮商品导购

商城客服支持根据关键词、真实分类、人民币预算和排序查询在售商品，持续调整条件、查询已展示候选的最新价格与库存，并在聊天中展示当前筛选条件和候选序号。

## 使用与验收

示例：

1. “找 200 元以内的 DeepSeek 玩偶”：查询匹配商品，展示当前分类、预算及 3～5 个候选。
2. “再便宜一点”：改为价格升序，继续保留原预算和分类。
3. “换成 GPT”：替换分类并移除冲突的旧品牌关键词，保留预算和排序。
4. “第二个还有货吗”：按之前展示的候选顺序绑定商品，再向 Java 查询最新库存。
5. “它现在多少钱”：继续查询已选商品；多个候选且尚未选定时要求用户明确选择。
6. “取消预算限制”：清空价格上下限并继续查询；“重新搜索”可重置所有条件。

没有匹配商品时保留条件，展示“取消预算限制”“换个分类”“重置筛选”等入口，用户点击或明确提出调整后才重新查询。查询失败不作为空结果，不改变上次成功条件。暂无库存的商品明确标注。推荐说明以本次商品资料、预算与分类匹配为依据，不补造优惠、评价或商品规格。

## 状态与工具

`ShoppingContext` 记录 `filters`、按展示顺序排列的 `candidateIds` 和 `selectedProductId`。筛选条件包括 `keyword`、`category`、`minPrice`、`maxPrice`、`sort`、`page`、`pageSize`。

| 工具 | 行为 |
|---|---|
| `search_products` | 只传发生变化的字段，省略的条件沿用当前状态；变更条件后回到第 1 页 |
| `search_products(clear_fields=["min_price", "max_price"])` | 用户明确取消预算时清空价格上下限 |
| `search_products(reset=true, ...)` | 用户开始全新选购时重置条件 |
| `get_product_detail(candidate_number=2)` | 将序号绑定到原候选 ID，查询当前商品详情 |
| `get_product_detail(use_selected=true)` | 查询已选商品；无唯一对象时要求选择 |

每轮仍最多调用 3 次业务工具。条件合并、价格区间校验和候选绑定由程序执行；模型负责识别需求和形成说明。同一轮的导购查询串行更新状态，防止并行条件修改互相覆盖。序号参照在本轮开始时固定，重新搜索或排序不会替换本轮用户所指的原商品。

## 保存与协议

查询结果通过 SSE `sources` 携带 `shopping`：

```json
{
  "kind": "products",
  "products": [{"id": 7, "name": "GPT 玩偶", "price": 129, "stock": 5}],
  "shopping": {
    "filters": {
      "keyword": null, "category": "gpt玩偶", "minPrice": null, "maxPrice": 200,
      "sort": "price_asc", "page": 1, "pageSize": 5
    },
    "candidateIds": [7],
    "selectedProductId": null
  }
}
```

登录后的状态复用 `mall_ai.conversation_turn.sources` 保存。Java 开始新轮次时返回本会话上一条已完成商品查询的 `shoppingContext`，即使该查询已超出最近 10 轮历史也可恢复。失败或停止后的重试从该轮之前的成功状态开始；已完成请求重放已有来源，不再次查询。Java 校验结构、字段、预算、分页、候选 ID 和敏感文字，归属继续由已验证 JWT 确定。

游客通过请求 `shopping_context` 携带当前页面内状态，前端只使用已完成轮次的结果；刷新后游客重新开始。持久化请求不接受客户端提供导购状态。商品 ID 只用于公开商品查询，价格和库存始终重新通过 Java 获取。

状态使用现有来源字段，启动方式和数据库结构沿用原会话记忆。更新后重启 Java/Python 并加载新前端代码。

## 验证

Python `test_shopping.py` 使用模拟模型和 Java HTTP 验证连续筛选、预算清空、全新搜索、冲突条件、原候选绑定、无唯一对象、无匹配、查询失败、并行条件合并、服务端状态读取及输入校验。

Java `ConversationPersistenceTests` 在 `MEMORY_INTEGRATION_TESTS=true` 时验证真实 MySQL 的长历史恢复、会话/账号隔离、失败重试、完成重放及非法状态拒绝，使用随机测试数据并回滚。

前端测试验证条件与序号展示、缺货提示、游客状态传递、无匹配时等待用户调整、失败重试及登录后的来源恢复。模型说明的实际质量可按上述链路在当前模型配置下进一步验收。
