# 校园集市 Java 工程

这是实验三的实现工程。当前已实现用户、商品、预约、订单、模拟支付、平台代交和售后的主体业务。各模块先实现可测试的业务逻辑，真实邮件、真实支付和 HTTP 联调后置。

## 工程文档

- [项目结构](项目结构.md)：当前文件树、计划模块和分层职责。
- [类与关系](类与关系.md)：已实现的 Java 类型、关键方法和协作关系。
- [模块实现记录](模块实现记录.md)：按业务模块汇总需求、实现过程和验收结果。
- [开发记录](开发记录.md)：每一步的改动、设计决定、验证结果和待办。
- [代码风格与复杂度分析](代码风格与复杂度分析.md)记录基于 Google Java Style 的项目规范、四空格缩进和检查方法。

## 版本管理

在 `main` 分支维护本目录。可以在仓库根目录执行 `git log --oneline -- code/` 查看实现提交。需求与设计基线的位置见[项目结构](项目结构.md)。

## 构建和运行

需要 JDK 17、Maven 和已启动的 MySQL 8.0 或更高版本。本机安装的是 MySQL 9.7。

运行 `mvn checkstyle:check` 单独检查生产和测试 Java 文件的风格。`mvn verify` 会运行测试并检查风格。格式化命令和项目例外见[代码风格与复杂度分析](代码风格与复杂度分析.md)。

### 初始化本地数据库

用 MySQL 客户端或 Workbench 登录本机 MySQL 的管理员账号。如果是第一次配置项目，在 SQL 窗口执行下面的语句，将占位文字换成你为应用账号设置的密码：

```sql
CREATE DATABASE IF NOT EXISTS campus_market CHARACTER SET utf8mb4;
CREATE USER 'campus_market_app'@'127.0.0.1' IDENTIFIED BY '替换为你的密码';
GRANT ALL PRIVILEGES ON campus_market.* TO 'campus_market_app'@'127.0.0.1';
```

已建好数据库和账号时不需要重复创建。应用账号的权限只授予本项目数据库。密码通过运行环境变量提供，不写入仓库。启动应用后，Flyway 会在 `flyway_schema_history` 中记录已执行的迁移：[V1—V4](src/main/resources/db/migration) 建立用户、验证码及角色数据，[V5](src/main/resources/db/migration/V5__create_product_catalog.sql) 建立商品和审核记录。以后修改表结构时增加新版本，保留已经执行过的迁移。

### 在 IntelliJ 运行

打开 `pom.xml` 并加载为 Maven 项目，刷新 Maven 依赖，确认项目 SDK 为 17。在 `CampusMarketApplication` 的运行配置里设置环境变量 `CAMPUS_MARKET_DB_PASSWORD`，然后运行 `main`。数据库地址和账号默认是 `jdbc:mysql://127.0.0.1:3306/campus_market`、`campus_market_app`。如果你的端口或账号不同，可同时设置 `CAMPUS_MARKET_DB_URL` 和 `CAMPUS_MARKET_DB_USER`。运行配置不要保存为共享项目文件。

学校邮箱域名通过运行配置的 `CAMPUS_MARKET_SCHOOL_EMAIL_DOMAINS` 提供。值填邮箱地址 `@` 后面的域名；有多个时用英文逗号分隔，例如 `students.example.edu,staff.example.edu`（示例域名）。本阶段用集成测试提供示例域名、测试密钥和发送器，日常运行无需填写测试配置。发码和校验尚未开放 HTTP 接口。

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

启动成功后，在 MySQL 中执行 `SHOW TABLES FROM campus_market;`，可查看用户、验证码、商品 `market_product`、商品审核记录 `market_product_review` 及迁移记录 `flyway_schema_history` 等表。集成测试只写测试库。

当前 Flyway 在 MySQL 9.7 上会输出版本兼容性提醒。请在独立测试库验证新迁移。

要运行数据库集成测试，另建本机 MySQL 数据库 `campus_market_test`，并为测试账号授权这个库。设置 `CAMPUS_MARKET_TEST_DB_URL`（例如 `jdbc:mysql://127.0.0.1:3306/campus_market_test`）、`CAMPUS_MARKET_TEST_DB_USER` 和 `CAMPUS_MARKET_TEST_DB_PASSWORD` 后执行 `mvn test`。未设置匹配的测试库地址时，数据库测试会跳过。

在 IntelliJ 可单独打开 [EmailVerificationFlowTest](src/test/java/cn/campusmarket/persistence/EmailVerificationFlowTest.java)，用类旁的运行按钮执行。上述三个变量需配置在这次 **JUnit** 的运行配置中。测试发送器在内存里接收验证码，覆盖发码、校验、重复登录、事务回滚和代交权限。需要单独看商品、订单和任务的归属规则时，可运行 [AccessPolicyTest](src/test/java/cn/campusmarket/user/domain/AccessPolicyTest.java)，无需配置 MySQL。

商品模块可在 IntelliJ 运行 [ProductDomainTest](src/test/java/cn/campusmarket/product/domain/ProductDomainTest.java) 检查规则，无需 MySQL。用相同的测试库变量配置 [ProductCatalogTest](src/test/java/cn/campusmarket/persistence/ProductCatalogTest.java) 的 JUnit 运行配置，可验证草稿、审核重提、下架和多条件查询。商品尚无显示接口。

用同样的测试库变量在 IntelliJ 运行 [TradeFlowTest](src/test/java/cn/campusmarket/persistence/TradeFlowTest.java)，可检验预约库存、订单状态、模拟付款和平台代交。Flyway V6—V9 依次新增预约与订单、取消记录、模拟资金和代交任务。模拟资金效果保存在执行用例时所连接数据库的 `simulated_fund_effect` 表中，测试只连接独立测试库。

售后也通过 `TradeFlowTest` 验证。V10 增加 `after_sale_request`、`after_sale_activity` 和 `simulated_return_fund_effect`，分别保存申请、处理记录和模拟退款资金效果。测试通过应用服务推进售后，模拟退款批次可通过 `AfterSaleRefundWork.processPending(...)` 显式执行。

平台管理通过同一组测试验证。V11 增加举报、限期账号限制和操作日志。举报、统计和日志查询的入口分别为 `ModerationService`、`TradeStatisticsService`、`AuditQueryService`。演示入口计划采用图形化 UI，线上资金流程使用模拟渠道。
