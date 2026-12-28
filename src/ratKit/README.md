# RatProtect 离线复测包 · 26.2

使用 JDK 25。解压整个 ZIP 后，在包含 `RunChecks.jar` 的目录打开终端。不要把 `fixtures` 下的任何文件装入日常客户端。运行器无需登录、游戏窗口或网络。

**已经在这台电脑构建过本分支**，并且保留了默认 Gradle 缓存时，直接运行以下命令。

```shell
java -jar RunChecks.jar
```

**使用本地已有的 Minecraft 文件** 时，依次给出未修改的 26.2 客户端 JAR、安装了 Minecraft 和 Fabric Loader 0.19.5 依赖的 libraries 目录、Fabric API 0.155.2+26.2 完整 JAR。下面的路径仅作示例。

```powershell
java -jar RunChecks.jar "D:\MC\versions\26.2\26.2.jar" "D:\MC\libraries" "D:\MC\mods\fabric-api-0.155.2+26.2.jar"
```

包内不含 Minecraft、游戏库、Java 运行环境或玩家资料。程序只在指定库目录匹配清单内的文件名和 SHA-256，不会下载缺少的依赖。若启动器改变了文件名或版本，使用已完成本分支构建的 Gradle 缓存。

预期显示 `Pinned PASS` 和 `Unapproved PASS`。每组都会在独立临时目录启动 Fabric，使用合成用户和本地认证替身，结束后清理。包括直接访问、反射、字段占位、方法句柄、注入读取、无敏感数据的 record 偏移限制、授权链、审计和通知队列。不会读取玩家账号，不会连接服务器，不会进行内存读取或扫描。该包不模拟实际鼠标和剪贴板，也不能证明其他模组或原生代码一定安全。
