# 校园集市 Java 工程

这是实验三的实现工程。当前只包含应用入口和状态接口，交易功能逐步加入。

## 工程文档

- [项目结构](项目结构.md)：当前文件树、计划模块和分层职责。
- [类与关系](类与关系.md)：已实现的 Java 类型、关键方法和协作关系。
- [开发记录](开发记录.md)：每一步的改动、设计决定、验证结果和待办。

## 版本管理

在 `main` 分支维护本目录。可以在仓库根目录执行 `git log --oneline -- code/` 查看实现提交。需求与设计基线的位置见[项目结构](项目结构.md)。

## 构建和运行

如果只想验证应用能启动，可在 IntelliJ IDEA 中打开 `pom.xml` 并加载为 Maven 项目。确认项目 SDK 为 17，然后打开 `CampusMarketApplication.java`，点击 `main` 方法旁的绿色运行按钮。等控制台出现 `Tomcat started on port 8080`，按下文请求状态接口。

### 打包成 JAR

需要 JDK 17 和 Maven。首次构建需要联网下载依赖。可以用 IntelliJ IDEA 打开本目录的 `pom.xml`，在 Maven 面板运行 `Lifecycle → package`。如果 Maven 已在 PATH 上，也可以在本目录的 PowerShell 中执行：

```powershell
mvn package
```

构建成功后，在本目录运行：

```powershell
java -jar target/campus-market-0.1.0-SNAPSHOT.jar
```

### 验证状态接口

保持应用运行，在另一个 PowerShell 窗口执行：

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/status
```

预期返回 `application` 为 `campus-market`、`status` 为 `UP`。这个接口只表明当前 Java 应用在响应请求。按 Ctrl+C 停止应用。
