# RatProtect · Minecraft 26.2

RatProtect 默认开启。它限制通过客户端 `User` 读取登录令牌的路径。读取用户名、UUID 等资料仍可正常使用。即使打开了保护，也请先检查模组来源，移除不信任的代码。

## 允许某个版本的模组读取令牌

默认没有第三方授权。只有在你信任某个版本并了解其用途时才放行。Devonian 等模组不会因显示名、包名、声称只在本地使用或暂未观察到上传而自动获得授权。**放行意味着该模组能取得明文令牌，RatProtect 无法控制它随后如何使用令牌。**

1. 在游戏目录的 `logs/latest.log` 查找 `[RatProtect] BLOCKED`。记录中的 `id@版本` 和 `jar-sha256` 描述的是调用方。摘要来自模组文件，与登录令牌无关。未知来源和摘要为 `-` 的条目无法授权。
2. 核对发布者、下载地址及所用版本的代码。用可信来源提供的副本或发布摘要独立核验文件。Windows 可用 `Get-FileHash .\mods\example.jar -Algorithm SHA256`，Linux 可用 `sha256sum mods/example.jar`。日志里的值本身不能证明发布者身份。
3. 在游戏目录下创建 UTF-8 文件 `config/kwrg/ratprotect.allowlist`，每行按顺序填入 Fabric 模组 ID、精确版本、64 位十六进制 JAR SHA-256，用空白分隔。下面是格式示意，请替换整行。不要填入登录令牌。

   ```text
   # 本地核验后的模组，每个文件单独授权
   example_mod 1.2.3 <已核验的64位SHA-256>
   ```

4. 重启客户端。更新、替换 JAR 或版本变化后需重新核验。删除相应行并重启即可撤销。文件缺失或读取失败时默认拒绝，格式错误的行会被忽略。显式点击 Kwrg 登录界面的复制按钮仍会把当前令牌放到系统剪贴板，请注意剪贴板同步和历史记录。

## 决策与通知

- 26.2 使用 `net.minecraft.client.User`。在 `getAccessToken()` 和 `getSessionId()` 方法入口分别判断权限。后者直接读取字段并拼出包含令牌的字符串。拒绝时两者均返回空字符串，不改动原始 `User` 或验证凭据。正常调用、反射调用方法和调用这些方法的方法句柄均会进入检查。Kwrg 的 `AccountUtil.getAccessToken()` 不授予调用者额外权限。
- 保留原版启动时创建用户及好友服务、多人握手 `authenticateServer` 和 Realms 的必要调用。只认可对应的实际类、方法及访问器组合。启动时调试日志的会话 ID 参数单独替换为固定占位符。迁移 Minecraft 版本时应重新核对上述调用点。
- 使用 [StackWalker](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/StackWalker.Option.html) 获取当前线程的实际类。以加载器和类的代码来源匹配唯一的 [Fabric 模组根路径](https://maven.fabricmc.net/docs/fabric-loader-0.19.3/net/fabricmc/loader/api/ModContainer.html)，按进程缓存匹配结果和文件摘要。共享根目录、无法归属的直接调用或归因失败会标为未知并阻止。开发目录可以识别，但不能用 JAR 摘要授权。
- 已授权的助手被其他模组同步调用时，调用链上识别出的未授权模组也会触发拒绝。客户端 tick、生命周期和连接事件的标准分发类只作为中间帧跳过。其他框架或跨模组调用可能需要单独核验。日志中的拦截条目标明触发拒绝的来源，无法据此判定恶意或是否发生上传。
- 本地日志只记录决定、模组标识、访问器和 JAR 摘要。放行和阻止均加入内存队列，玩家进入世界、HUD 可见或打开聊天界面时在客户端线程投递。阻止另有 Kwrg 错误通知，默认位于右下角，遵循玩家 HUD 设置。同一来源和决定每分钟最多记录一次，已排队的相同记录不重复。待发队列和一分钟内的去重表各限 64 条，超限省略新提示，投递至少间隔 1.5 秒。此限制不会放行请求。

## 安全边界

反射调用方法和[直接读取字段](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/Field.html)是不同路径。直接字段访问、其他 Mixin 生成的字段访问器、构造参数、启动参数、authlib 或 Realms 内的副本、剪贴板、Unsafe、[JNI](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/functions.html) 和原生内存访问都可能绕过这里的检查。同进程代码还可能修改白名单、替换文件、改写类或伪装调用位置。混入其他类的代码及异步任务可能丢失原始来源。没有提示不能证明令牌没有泄露。

Java 25 [不再支持启用 Security Manager](https://docs.oracle.com/en/java/javase/25/security/security-manager-is-permanently-disabled.html)。同进程的 C# 组件无法给这些明文副本增加独立的权限边界，还会引入平台、JVM 版本和崩溃风险。RatProtect 不引入原生组件、内存扫描或进程注入。对不信任的代码，应避免加载，或在不带真实账号、凭据和共享剪贴板的隔离环境中评估。

## 回归检查

使用 JDK 25 运行 `bash gradlew checkRatProtectAllow checkRatProtectBlock` 或 Windows 下的 `.\gradlew.bat checkRatProtectAllow checkRatProtectBlock`。两项测试也由 `build` 执行。它们在 `build/ratTest/` 下以 Fabric Loader 加载打包后的 Kwrg 和同名的两个测试模组，使用合成用户、本地会话服务替身及未发送的 Realms 请求对象。测试不会登录真实账户。测试模组不会打包进发布 JAR。
