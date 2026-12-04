# 多收货地址

商城个人中心的“收货地址”页签提供地址簿，可新增、编辑、删除、设为默认，并通过下拉框切换查看。每个地址保存可选标签、独立收货手机号和详细地址，收货人沿用当前账号用户名；个人资料中的手机号不随地址切换改变。每账号最多保存20个有效地址。

确认订单页默认选择默认地址，支持下拉切换，立即购买、购物车结算和秒杀都提交所选地址。刷新后保留页面内的选择；从管理地址返回时，通过 `addressId` 选中刚保存或正在查看的地址。该参数只匹配服务端返回的本人地址列表，不接收其他账号的地址。选择变化会改变订单请求内容，复用已有下单幂等规则；同地址的失败和刷新重试仍使用原请求号。

## 数据库升级

已有业务库执行 [upgrade-shipping-addresses.sql](../api/src/main/resources/db/upgrade-shipping-addresses.sql)。脚本新增 `shipping_address`，将有效手机号与非空详细地址组成的旧个人收货资料迁入默认地址；已有地址簿不被覆盖，已删除地址不被恢复。新建库的 `schema.sql` 包含新表。

也可在 `api/` 下用 PowerShell 运行仓库内的升级工具，连接信息取自 `.env`，不输出凭据：

```powershell
mvn.cmd -DskipTests compile dependency:build-classpath "-Dmdep.outputFile=target/shipping-address-classpath.txt"
$shippingClasspath = (Get-Content -LiteralPath target/shipping-address-classpath.txt -Raw).Trim()
java -cp $shippingClasspath tools/UpgradeShippingAddresses.java
```

升级后重启 Java 服务。旧个人资料中的 `receiverAddress` 为兼容旧接口保留，商城收货地址改为在独立地址页签维护；管理员原个人资料页面保持现有字段。

## 接口与默认地址

| 接口 | 用途 |
|---|---|
| `GET /user/addresses` | 查询本人有效地址，默认地址优先 |
| `POST /user/addresses/create` | 新增地址 |
| `POST /user/addresses/{id}/update` | 修改本人地址 |
| `POST /user/addresses/{id}/default` | 设置默认地址 |
| `POST /user/addresses/{id}/delete` | 删除本人地址 |

新增、编辑的请求为 `{label, receiverPhone, receiverAddress, isDefault}`，账号身份只来自 JWT。标签最多32个字符，收货手机号必须有效，详细地址非空且最多255个字符。客户端夹带 `userId` 不改变身份；不存在、已删除与其他账号的地址均不能修改。

首个地址自动设为默认，编辑默认地址保留默认状态；设置其他地址为默认会替换原默认地址。删除默认地址后，自动将剩余地址中的第一条设为默认；全部删除后下单按钮禁用。写操作在事务中锁账号行，生成列唯一索引再次保证同账号最多一个有效默认地址。删除使用 `deleted_at`，列表只返回有效地址。

订单继续保存下单时手机号和详细地址的快照，编辑或删除地址不改变历史订单；收货人继续按现有用户名规则展示。地址修改不额外影响商品库存、金额、支付或秒杀排队流程。

## 验证

- `ShippingAddressControllerTests`：JWT 身份、匿名拒绝、字段校验与响应脱敏。
- `ShippingAddressPersistenceTests`：真实数据库事务内验证默认地址切换、编辑、删除、数量上限及账号隔离；测试数据随事务回滚，不发送真实邮件、消息或支付请求。
- `AddressBook.spec.ts`：地址下拉切换、保存与返回下单、失败重试、默认地址和删除确认。
- `CheckoutView.spec.ts`：所选地址提交、刷新后失败重试、切换地址后新请求号、空地址簿和现有订单／秒杀流程。
- 前端类型检查与生产构建。
