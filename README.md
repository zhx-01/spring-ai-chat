# spring-ai-chat
通过spring ai对接大模型实现聊天功能

## 环境准备

| 项目 | 版本 | 环境准备 |
| --- | --- | --- |
| JDK | 25 | 安装 JDK 25，并将 `JAVA_HOME` 指向该版本。 |
| Apache Maven | 3.10.0 | 使用项目自带的 Maven Wrapper。 |
| Spring Boot | 4.2.1 | 由 `pom.xml` 中的 Spring Boot 父 POM 指定。 |
| Spring AI | 2.1.1 | 由 `pom.xml` 中的 Spring AI BOM 统一管理。 |
| DeepSeek | `deepseek-flash` | 在 [DeepSeek 开放平台](https://platform.deepseek.com/) 创建 API Key，启动时通过 `DEEPSEEK_API_KEY` 环境变量传入。 |

在项目根目录运行 `./mvnw --version`，确认 Maven 为 3.10.0、Java 为 25。Windows 下使用 `mvnw.cmd`。

设置 `DEEPSEEK_API_KEY` 后，运行 `./mvnw spring-boot:run`。浏览器打开 `http://127.0.0.1:8080/` 即可试用 VPN 报障助手。

执行 `./mvnw clean verify` 可完成编译、集成测试和打包。集成测试使用本地模拟 DeepSeek 服务，可直接运行。

## 项目结构

```text
spring-ai-chat/
├── .gitignore
├── .mvn/
│   └── wrapper/
│       └── maven-wrapper.properties   # 锁定 Maven 3.10.0
├── mvnw
├── mvnw.cmd
├── pom.xml
├── README.md
└── src/
    ├── main/
    │   ├── java/com/example/itdesk/
    │   │   ├── ItDeskApplication.java # Spring Boot 启动类
    │   │   └── ChatController.java    # 同步聊天与 SSE 接口
    │   └── resources/
    │       ├── application.yml        # DeepSeek 和服务配置
    │       └── static/
    │           └── index.html         # VPN 报障聊天页
    └── test/
        └── java/com/example/itdesk/
            └── ChatHttpTest.java      # 聊天接口集成测试
```
