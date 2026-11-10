# 校园集市 Java 工程

这是实验三的实现工程。当前已有应用入口、状态接口、数据库初始化、邮箱验证规则和接入 MySQL 发送历史的验证码发放准备逻辑。

## 工程文档

- [项目结构](项目结构.md)：当前文件树、计划模块和分层职责。
- [类与关系](类与关系.md)：已实现的 Java 类型、关键方法和协作关系。
- [模块实现记录](模块实现记录.md)：按业务模块汇总需求、实现过程和验收结果。
- [开发记录](开发记录.md)：每一步的改动、设计决定、验证结果和待办。

## 版本管理

在 `main` 分支维护本目录。可以在仓库根目录执行 `git log --oneline -- code/` 查看实现提交。需求与设计基线的位置见[项目结构](项目结构.md)。

## 构建和运行

需要 JDK 17、Maven 和已启动的 MySQL 8.0 或更高版本。本机安装的是 MySQL 9.7。

### 初始化本地数据库

用 MySQL 客户端或 Workbench 登录本机 MySQL 的管理员账号。如果是第一次配置项目，在 SQL 窗口执行下面的语句，将占位文字换成你为应用账号设置的密码：

```sql
CREATE DATABASE IF NOT EXISTS campus_market CHARACTER SET utf8mb4;
CREATE USER 'campus_market_app'@'127.0.0.1' IDENTIFIED BY '替换为你的密码';
GRANT ALL PRIVILEGES ON campus_market.* TO 'campus_market_app'@'127.0.0.1';
```

已建好数据库和账号时不需要重复创建。应用账号的权限只授予本项目数据库。密码通过运行环境变量提供，不写入仓库。启动应用后，Flyway 会在 `flyway_schema_history` 中记录已执行的迁移：[V1](src/main/resources/db/migration/V1__create_market_user.sql) 创建 `market_user`，[V2](src/main/resources/db/migration/V2__create_email_verification_history.sql) 创建 `email_verification_history`。以后修改表结构时增加新版本，保留已经执行过的迁移。

### 在 IntelliJ 运行

打开 `pom.xml` 并加载为 Maven 项目，刷新 Maven 依赖，确认项目 SDK 为 17。在 `CampusMarketApplication` 的运行配置里设置环境变量 `CAMPUS_MARKET_DB_PASSWORD`，然后运行 `main`。数据库地址和账号默认是 `jdbc:mysql://127.0.0.1:3306/campus_market`、`campus_market_app`。如果你的端口或账号不同，可同时设置 `CAMPUS_MARKET_DB_URL` 和 `CAMPUS_MARKET_DB_USER`。运行配置不要保存为共享项目文件。

启用学校邮箱发码逻辑时，在同一运行配置的「环境变量」中添加 `CAMPUS_MARKET_SCHOOL_EMAIL_DOMAINS`。值填邮箱地址 `@` 后面的域名；有多个时用英文逗号分隔，例如 `students.example.edu,staff.example.edu`（示例域名）。不设置时 Spring 不创建发码对象。当前只有发码准备逻辑，可以运行用户模块的测试验证，尚无发码接口或实际邮件发送。

### 打包成 JAR

首次构建需要联网下载依赖。可在 IntelliJ 的 Maven 面板运行 `Lifecycle → package`，或在本目录的 PowerShell 中执行：

```powershell
mvn package
```

构建成功后，在本目录的新 PowerShell 窗口设置连接参数并启动。若已自定义应用账号或数据库地址，把前两项改成实际值：

```powershell
$env:CAMPUS_MARKET_DB_USER = 'campus_market_app'
$env:CAMPUS_MARKET_DB_URL = 'jdbc:mysql://127.0.0.1:3306/campus_market'
$env:CAMPUS_MARKET_DB_PASSWORD = [System.Net.NetworkCredential]::new(
    '', (Read-Host 'MySQL 应用账号密码' -AsSecureString)).Password
try {
    java -jar target/campus-market-0.1.0-SNAPSHOT.jar
} finally {
    Remove-Item Env:CAMPUS_MARKET_DB_PASSWORD -ErrorAction SilentlyContinue
}
```

如果 IntelliJ 报 `Access denied`（MySQL 1045），先用 MySQL 客户端连接相同地址、端口和账号，手动验证密码。客户端能登录时，再用上面的方式启动 JAR；如果 JAR 能启动，回到 IntelliJ 核对当前运行配置的三个变量。切换启动方式前，先停止上一份应用，避免占用同一个 HTTP 端口。

### 验证状态接口

保持应用运行，在另一个 PowerShell 窗口执行：

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/status
```

预期返回 `application` 为 `campus-market`、`status` 为 `UP`。这个接口只表明当前 Java 应用在响应请求。按 Ctrl+C 停止应用。

### 验证迁移和持久性

启动成功后，在 MySQL 中执行 `SHOW TABLES FROM campus_market;`，应看到 `market_user`、`email_verification_history` 和 `flyway_schema_history`。验证码发送历史表只保存邮箱与最近发送时间；实际发邮件接入之前，正常运行时该表不会新增记录。

当前 Flyway 在 MySQL 9.7 上会输出版本兼容性提醒。项目已在临时 MySQL 9.7.2 上实测通过 V1、V2 迁移；后续添加迁移时继续在测试库验证。

要运行数据库集成测试，另建本机 MySQL 数据库 `campus_market_test`，并为测试账号授权这个库。设置 `CAMPUS_MARKET_TEST_DB_URL`（例如 `jdbc:mysql://127.0.0.1:3306/campus_market_test`）、`CAMPUS_MARKET_TEST_DB_USER` 和 `CAMPUS_MARKET_TEST_DB_PASSWORD` 后执行 `mvn test`。未设置匹配的测试库地址时，数据库测试会跳过。测试使用随机邮箱，检查用户邮箱唯一、应用重启后仍能读到用户和发送历史，以及发码逻辑会根据历史拒绝过早重发。
