# RatProtect · Minecraft 26.2

RatProtect 默认开启。它限制客户端登录令牌的读取，并减少游戏中长期保存的明文副本。读取用户名、UUID 等资料仍可正常使用。即使打开了保护，也请先检查模组来源，移除不信任的代码。

## 允许某个版本的模组读取令牌

默认没有第三方授权。只有在你信任某个版本并了解其用途时才放行。Devonian 等模组不会因显示名、包名、声称只在本地使用或暂未观察到上传而自动获得授权。**放行意味着该模组能取得明文令牌，RatProtect 无法控制它随后如何使用令牌。**

1. 在游戏目录的 `logs/latest.log` 查找 `[RatProtect] BLOCKED`。记录中的 `id@版本` 和 `jar-sha256` 描述的是调用方。摘要来自模组文件，与登录令牌无关。未知来源和摘要为 `-` 的条目无法授权。
2. 核对发布者、下载地址及所用版本的代码。用可信来源提供的副本或发布摘要独立核验文件。Windows 可用 `Get-FileHash .\mods\example.jar -Algorithm SHA256`，Linux 可用 `sha256sum mods/example.jar`。日志里的值本身不能证明发布者身份。
3. 在游戏目录下创建 UTF-8 文件 `config/kwrg/ratprotect.allowlist`，每行按顺序填入 Fabric 模组 ID、精确版本、64 位十六进制 JAR SHA-256，用空白分隔。下面是格式示意，请替换整行。不要填入登录令牌。

   ```text
   # 本地核验后的模组，每个文件单独授权
   example_mod 1.2.3 <已核验的64位SHA-256>
   ```

4. 重启客户端。更新、替换 JAR 或版本变化后需重新核验。删除相应行并重启即可撤销。文件缺失或读取失败时默认拒绝，格式错误的行会被忽略。

## 凭据在哪里使用

| 位置 | 保护措施 | 何时仍有明文 |
| --- | --- | --- |
| 游戏启动 | 原版选项解析完成后清空传入 `Main` 的标准令牌参数值，移除 Fabric Loader 已解析的 `accessToken` 项 | 启动器、操作系统命令行、JVM 启动信息、选项解析器和更早运行的代码可能仍有副本 |
| `User.accessToken` | 构造时只写空字符串，两个访问器分别检查权限 | 原版认证、多人握手、必要的 Realms 调用和用户明确授权的模组 |
| authlib 9.0.75 的 `MinecraftClient.accessToken` | 原字段只保留空串或匿名客户端的 `null`。由用户和好友服务创建的客户端限制为相关服务调用 | 构造认证请求头时，匿名客户端不添加该请求头 |
| `RealmsClient.sessionId` 和 `FileUpload.sessionId` | 原字段只写空串，在内部请求构造位置按需还原。模组自行构造上传对象时仍检查发起者 | 生成会话 Cookie 时 |
| Kwrg 账号切换 | 移除复制当前令牌的按钮及特殊豁免。输入框遮蔽显示，禁用复制、剪切和内容朗读，提交或关闭时清空。验证后交给主线程的是已受保护的 `User` | 输入期间和验证请求中。粘贴前已有的系统剪贴板和历史记录不受控制 |

Fabric Loader 0.19 的公开 API 仅返回参数副本。清理使用内部 API，遇到不兼容版本或只读的额外参数会记录固定警告，继续原版启动。这个步骤无法清理所有启动参数来源。

每个受保护的对象分别使用 JDK SunJCE 的 [AES-GCM](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/javax/crypto/Cipher.html) 和独立随机密钥。密钥、密文、对象绑定和调用规则放在单独的 [Java 模块层](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ModuleLayer.html) 内，类路径上只保留受检查的入口。模组不会把它们写入磁盘，也没有全局令牌表。每次使用后清除代码直接持有的临时字节数组。模块加载或加密失败会阻止相应对象构造，可能导致客户端无法启动，不会退回到明文保存。需要带 SunJCE 的完整 JDK 25 运行环境。

## 决策与通知

- 26.2 使用 `net.minecraft.client.User`。在 `getAccessToken()` 和 `getSessionId()` 方法入口分别判断权限。后者会拼出包含令牌的字符串。拒绝时两者均在还原凭据前返回空字符串。正常调用、反射调用方法和调用这些方法的方法句柄均会进入检查。Kwrg 的 `AccountUtil.getAccessToken()` 不授予调用者额外权限。
- 保留原版启动时创建用户及好友服务、多人握手 `authenticateServer` 和 Realms 的必要调用。只认可对应的实际类、方法及访问器组合。启动时调试日志的会话 ID 参数单独替换为固定占位符。直接调用封装对象或跳过预期调用路径会被拒绝并进入同一审计队列。升级 Minecraft、authlib 或 Loader 后应重新核对上述调用点和字段布局。
- 使用 [StackWalker](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/StackWalker.Option.html) 获取当前线程的实际类。以加载器和类的代码来源匹配唯一的 [Fabric 模组根路径](https://maven.fabricmc.net/docs/fabric-loader-0.19.3/net/fabricmc/loader/api/ModContainer.html)，按进程缓存匹配结果和文件摘要。共享根目录、无法归属的直接调用或归因失败会标为未知并阻止。开发目录可以识别，但不能用 JAR 摘要授权。
- 已授权的助手被其他模组同步调用时，调用链上识别出的未授权模组也会触发拒绝。客户端 tick、生命周期和连接事件的标准分发类只作为中间帧跳过。其他框架或跨模组调用可能需要单独核验。日志中的拦截条目标明触发拒绝的来源，无法据此判定恶意或是否发生上传。
- 访问日志只记录决定、模组标识、访问位置和 JAR 摘要。放行和阻止均加入内存队列，玩家进入世界、HUD 可见或打开聊天界面时在客户端线程投递。阻止另有 Kwrg 错误通知，默认位于右下角，遵循玩家 HUD 设置。同一来源和决定每分钟最多记录一次，已排队的相同记录不重复。待发队列和一分钟内的去重表各限 64 条，超限省略新提示，投递至少间隔 1.5 秒。此限制不会放行请求。

## 安全边界

直接读取上表所列原字段只得到占位值。它没有经过受保护的方法，因此**不会自动生成拦截记录**。Java 模块没有向模组开放内部包，普通[深反射](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html)无法打开私有存储。内部使用私有 record，[OpenJDK 25 的 sun.misc.Unsafe](https://github.com/openjdk/jdk25u/blob/master/src/jdk.unsupported/share/classes/sun/misc/Unsafe.java#L848-L855) 也会拒绝为 record 字段提供这一类偏移量。这只限制了部分访问路径。

**密钥和数据仍在同一 JVM。** 原版和已授权的模组需要明文字符串。Java 字符串、认证请求、网络库或垃圾回收器留下的副本无法保证被及时擦除。拥有同一权限的恶意代码可能改写类、改变调用环境、滥用已获授权的操作或接触正在使用的数据。其他 Mixin、跨线程调度也可能破坏归因。更高权限的 JVM 操作、Unsafe、[JNI](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/functions.html)、原生代码、同一系统账户可访问的进程信息和文件均超出可靠隔离范围。没有提示不能证明令牌没有泄露。

Java 25 [不再支持启用 Security Manager](https://docs.oracle.com/en/java/javase/25/security/security-manager-is-permanently-disabled.html)。同进程 C# 组件不能建立独立权限边界。要让游戏 JVM 完全不接收原始令牌，需要受信任的启动器和独立权限下的认证服务只提供受限操作，同时替换依赖明文的认证流程和模组接口。单独安装本模组不能满足这些条件。没有添加原生组件、驱动、内存扫描或注入工具。不要加载不信任的模组，或在没有真实账号、凭据及共享剪贴板的隔离环境中评估。

## 回归检查

使用 JDK 25 运行 `bash gradlew checkRatProtectAllow checkRatProtectBlock` 或 Windows 下的 `.\gradlew.bat checkRatProtectAllow checkRatProtectBlock`。两项测试也由 `build` 执行。加上 `-Ploader_version=0.19.3` 可复测支持的最低 Loader 版本。

测试在 `build/ratTest/` 下加载打包后的 Kwrg 和两个同名测试模组。使用合成用户验证直接调用、反射、方法句柄、多账号并发、旧字段占位、模块封装、启动参数清理、授权及通知队列。原版多人握手使用本地会话替身，authlib 和 Realms 请求使用离线替身验证请求构造。测试不登录真实账户，不发送认证或上传请求，不运行 Unsafe 或 JNI 绕过代码。测试模组不进入发布 JAR。
