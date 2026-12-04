# 压测工具

- [商品接口](product/README.md)：JMeter 计划、搜索词、运行入口和 SQL。
- [秒杀流程](seckill/README.md)：独立测试库准备、同步与线程池对比、轮询与结果报告。
- [按日期分类的历史归档](../../docs/performance/README.md)：每次运行的报告、SQL 版本、测试计划和本地原始数据。

商品压测兼容入口仍为 `run.cmd`，现在每次运行生成独立日期目录，不覆盖同名历史记录。
