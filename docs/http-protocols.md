# Java HTTP/2 与 Python HTTP/1.1

Java 的 HTTPS 入口支持 HTTP/2，同时接受 HTTP/1.1 客户端。Java 调用 Python 的工具管理、模型状态和知识处理客户端固定使用 HTTP/1.1，并复用连接；Python 的 FastAPI/Uvicorn 入口保持 HTTP/1.1，避免带 POST 请求体的 h2c 升级失败。

| 连接 | 协议与地址 |
|---|---|
| 浏览器 → Java | 启用 HTTPS 后通过 ALPN 协商 HTTP/2，默认 `https://localhost:8443` |
| Java → Python | HTTP/1.1，默认 `http://127.0.0.1:8000` |
| Python → Java | HTTP/1.1，HTTPS 配置下的本机入口为 `http://127.0.0.1:8080` |

`application.yaml` 开启 HTTP/2 支持。浏览器通常需要可信 HTTPS 才会使用 HTTP/2；普通 `http://localhost:8080` 访问仍使用 HTTP/1.1。服务端支持 HTTP/2 与 Java HTTP 客户端的版本设置相互独立。

## 本地启用

在 `api/` 中生成开发证书：

```powershell
.\tools\NewLocalHttpsCertificate.ps1
```

脚本生成仅用于 localhost、127.0.0.1 和 ::1 的一年期自签名证书，密钥保存在被 Git 忽略的 `.certs/localhost.p12`，随机密码与路径写入本地 `.env`。已有密钥库时拒绝覆盖；脚本不自动改变系统证书信任或启动配置。

确认使用该本地开发证书后，可将其公钥证书加入当前用户的 Windows 信任库：

```powershell
Import-Certificate -FilePath .\.certs\localhost.cer -CertStoreLocation Cert:\CurrentUser\Root
```

信任完成后，在 `api/.env` 添加 `spring.profiles.active=https`，重启 Java。也可仅为本次启动指定配置：

```powershell
mvn.cmd '-Dspring-boot.run.profiles=https' spring-boot:run
```

Java HTTPS 默认监听 8443，同时增加仅监听 127.0.0.1 的 HTTP/1.1 8080 入口，复用相同的权限校验和业务接口。Python 的 `JAVA_API_BASE_URL=http://127.0.0.1:8080` 保持可用，不需要关闭证书校验。

将 `web/.env` 的 `APP_BASE_URL` 改为 `https://localhost:8443` 并重启 Vite，浏览器 API 请求和通知 WSS 即使用 Java HTTPS 入口。客服继续通过 `/ai-api` 代理访问 Python。浏览器开发者工具的 Network 面板可添加 Protocol 列确认 `h2`；支持 HTTP/2 的 curl 可使用 `curl --http2 https://localhost:8443/product`。

## 线上配置

启用 `https` 配置，并设置正式域名对应的 PKCS12 证书：

```properties
spring.profiles.active=https
HTTPS_PORT=8443
HTTPS_KEY_STORE=file:/run/secrets/server.p12
HTTPS_KEY_STORE_PASSWORD=由部署环境提供
HTTPS_KEY_STORE_TYPE=PKCS12
HTTPS_KEY_ALIAS=证书中的实际别名
INTERNAL_HTTP_PORT=8080
```

密钥和密码不入库。正式前端配置对应 HTTPS 地址；同机 Python 可以继续使用 127.0.0.1:8080。跨主机的 Python 应通过可信 HTTPS 访问 Java，HTTPX 仍可使用 HTTP/1.1。`INTERNAL_HTTP_PORT=0` 可关闭本机明文入口，端口不得与 HTTPS 端口重复。

## 验证

```powershell
# api/
mvn.cmd '-Dtest=HttpProtocolConfigurationTests,ToolControlServiceTests,ModelStatusServiceTests,PythonKnowledgeProcessorTests' test
```

协议测试使用临时证书和独立 Tomcat，不连接商城数据库，不修改系统信任库，验证 HTTPS 实际协商 HTTP/2、HTTPS 的 HTTP/1.1 兼容，以及供 Python 使用的本机 HTTP/1.1 入口。三个 Python 客户端测试检查请求不携带 h2c 升级头。
