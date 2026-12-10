# web

商品导购展示当前预算、分类、关键词、排序和候选序号，支持缺货提示、无匹配后的明确调整、游客多轮状态与登录会话恢复。协议及验证见 [商品导购](../docs/product-shopping.md)。

商城顶部栏购物车右侧的 AI 按钮控制右下角“智能客服”入口，默认隐藏；开启或关闭的选择保存在浏览器中，切换页面、刷新或下次访问后恢复。关闭时收起窗口并停止等待，当前页面的聊天记录保留。客服可发送消息、连续追问、停止等待、重试失败消息和新建对话。游客、普通用户、管理员与超级管理员在商城页面均可使用，管理端和登录页不显示。窗口支持中英文和深色模式。登录会话由 Java 保存，刷新或重新登录后恢复本人会话；新对话保留既有历史，删除会话需要确认。游客使用页面内的上下文，刷新后重新开始，账号变化时重载本人会话。协议见 [会话记忆](../docs/conversation-memory.md)。

客服回复通过 SSE 实时追加文字，生成时显示打字光标，支持 Markdown 加粗、列表、段落、链接和代码块；原始 HTML 与图片不会执行或加载，用户输入仍按纯文本显示。停止或流中途失败后保留已生成的文字，重试会清除该条未完成回复并重新生成；只有成功完成的回复进入后续上下文。

客服已支持商品搜索、预算筛选、分类、最新价格与库存和本人订单查询。查询时显示进度，结果提供商品／订单页面入口，后续可继续询问某个候选。登录令牌只通过请求头发给 Python，由 Java `/user/profile` 验证，再由 Java 订单接口检查归属；游客可查商品，查询个人订单会提示登录。窗口不传递或展示收货手机号、地址等资料，已接入聊天内本人订单选择、退款理由收集与确认卡片，用户确认后提交申请，后台沿用原订单审核流程。操作及升级见 [聊天退款申请](../docs/chat-refund.md)。

先在 `ai-project/` 中启动 `uv run fastapi dev`，再在 `web/` 中运行 `npm run dev`。浏览器通过 `fetch` 读取 `/ai-api/chat/stream` 的 SSE 响应；Vite 默认转发到 Python 的 `http://127.0.0.1:8000/chat/stream`，可在 `web/.env` 中使用 `AI_PROXY_TARGET` 修改目标地址。模型密钥仅保存在 Python 的 `.env` 中。

前端配置模板见 `.env.example`。生产部署时，将 `/ai-api/` 反向代理到 Python 服务并移除 `/ai-api` 前缀，关闭响应缓冲和缓存（Nginx 使用 `proxy_buffering off; proxy_cache off;`），代理超时须大于模型超时（默认 60 秒）。服务每 15 秒发送 SSE 心跳，前端总等待上限为 70 秒；停止、新建对话、隐藏客服或切换账号会中止当前流，服务端取消模型和商城查询。游客由前端传递最近最多10轮成功对话，登录用户由服务端加载近期成功对话及较早摘要，上下文不超过16000字符。知识检索与来源卡片已接入，配置见 [RAG 说明](../docs/rag.md)。

前端使用 Vue 3、TypeScript、Vite 和 Pinia，包含商城、管理端及智能客服窗口。Node 版本要求为 `^22.18.0 || >=24.12.0`，以 `package.json` 为准。

## Recommended IDE Setup

[VS Code](https://code.visualstudio.com/) + [Vue (Official)](https://marketplace.visualstudio.com/items?itemName=Vue.volar) (and disable Vetur).

## Recommended Browser Setup

- Chromium-based browsers (Chrome, Edge, Brave, etc.):
  - [Vue.js devtools](https://chromewebstore.google.com/detail/vuejs-devtools/nhdogjmejiglipccpnnnanhbledajbpd)
  - [Turn on Custom Object Formatter in Chrome DevTools](http://bit.ly/object-formatters)
- Firefox:
  - [Vue.js devtools](https://addons.mozilla.org/en-US/firefox/addon/vue-js-devtools/)
  - [Turn on Custom Object Formatter in Firefox DevTools](https://fxdx.dev/firefox-devtools-custom-object-formatters/)

## Type Support for `.vue` Imports in TS

TypeScript cannot handle type information for `.vue` imports by default, so we replace the `tsc` CLI with `vue-tsc` for type checking. In editors, we need [Volar](https://marketplace.visualstudio.com/items?itemName=Vue.volar) to make the TypeScript language service aware of `.vue` types.

## Customize configuration

See [Vite Configuration Reference](https://vite.dev/config/).

## Project Setup

```sh
npm install
```

### Compile and Hot-Reload for Development

```sh
npm run dev
```

### Type-Check, Compile and Minify for Production

```sh
npm run build
```

### Run Unit Tests with [Vitest](https://vitest.dev/)

```sh
npm run test:unit
```

### Lint with [ESLint](https://eslint.org/)

```sh
npm run lint
```
