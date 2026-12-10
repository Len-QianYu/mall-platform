# 客服工具管理

管理员与超级管理员通过后台侧边栏“工具管理”（`/admin/tools`）控制 LangGraph 客服工具调用。页面使用 Vue Flow，按 LangChain → RAG → LangGraph 排列，下面连接商品查询、本人订单、退款申请三组业务工具，支持画布平移、缩放、中英文和深色模式。

RAG 节点的开关控制 `search_knowledge`；LangGraph 节点的开关控制所有工具调用。商品、订单和退款节点包含各工具的独立开关。修改后自动保存并立即生效，节点状态、连线与启用数量跟随服务端返回的配置。总开关关闭时保留各工具的独立选择，重新开启后恢复。

鼠标移到任意开关所在的整行时，会显示关闭该开关的具体影响；停留期间持续显示，移开后隐藏。总开关、RAG 与七项工具都有独立说明，禁用状态仍可查看，支持中英文。退款说明包含已有确认卡片、取消、商城订单页申请和管理员审核的边界。

连线展示能力关系，实际执行仍由 LangGraph 按需编排，不要求每轮经过全部节点。关闭 RAG 不影响商品和订单查询。

## 生效边界

模型请求仅携带启用的工具，并收到停用能力说明。LangGraph 在工具执行前再次检查开关，即使模型返回已停用工具，或管理员在模型等待期间关闭工具，也不会执行对应业务请求，而是返回 `TOOL_DISABLED`。普通聊天、SSE 与 DeepSeek／千问保底使用同一检查。

已开始的工具执行继续完成。关闭总开关或退款工具后，已有退款确认卡片也无法通过聊天提交，取消仍可使用；商城订单页退款及后台审核不受影响，已提交申请不回滚。身份验证和会话保存继续正常执行。

## 接口和持久化

| 接口 | 权限与行为 |
|---|---|
| `GET /admin/ai/tools/config` | Java JWT 鉴权，仅 `admin`／`super_admin` 可读 |
| `POST /admin/ai/tools/config` | 相同管理员权限，修改开关 |
| `GET /internal/tools/config` | Python 内部接口，校验服务凭据 |
| `POST /internal/tools/config` | Python 校验工具名称及布尔值，保存后返回配置 |

修改总开关：`{"enabled": false}`；修改单项：`{"tools": {"search_products": false}}`。只允许已注册的七项工具，不开放自定义工具或接口。Java 使用白名单 DTO，不向浏览器返回凭据。

内部调用复用模型状态配置：Java 使用 `MODEL_STATUS_PYTHON_BASE_URL`、`MODEL_STATUS_SERVICE_TOKEN`、`MODEL_STATUS_TIMEOUT`，Python 使用 `MODEL_STATUS_SERVICE_TOKEN`；未单独设置 token 时双方使用 `KNOWLEDGE_SERVICE_TOKEN`。内部请求头为 `X-Model-Status-Token`。

Python 的 `TOOLS_CONFIG_PATH` 默认是 `ai-project/data/tool-config.json`，相对路径按 `ai-project/` 解析。通过临时文件和原子替换保存，保存成功后才更新当前进程的开关，重启自动读取。配置文件不入 Git，目录需可写；容器部署需挂载持久化目录。配置损坏会阻止启动，避免意外重新启用已关闭的工具。手工修改文件需重启。

当前适用于单个 Python 实例，多实例部署需共享配置存储和跨实例更新机制，无需数据库迁移。服务错误或保存请求失败时，页面清除旧状态并提示刷新，避免请求超时后继续基于过期配置操作。

## 验证

```powershell
# ai-project/
.\.venv\Scripts\python.exe -m pytest -q
# api/
mvn.cmd '-Dtest=AdminToolControlControllerTests,ToolControlServiceTests' test
# web/
npm run test:unit -- --run src/__tests__/ToolControlView.spec.ts
npm run build
```

回归覆盖权限、非法参数、保存失败、重启恢复、七项工具的普通聊天／SSE 执行拦截、模型等待期间关闭、保底模型、退款确认提交与取消，以及流程节点、连线和开关的绑定。
