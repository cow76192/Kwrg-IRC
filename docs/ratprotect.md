# RatProtect · Minecraft 26.2

RatProtect 默认开启。它限制客户端登录令牌的读取，并减少游戏中长期保存的明文副本。读取用户名、UUID 等资料仍可正常使用。即使打开了保护，也请先检查模组来源，移除不信任的代码。

## 允许某个版本的模组读取令牌

默认没有第三方授权。只有在你信任某个版本并了解其用途时才放行。Devonian 等模组不会因显示名、包名、声称只在本地使用或暂未观察到上传而自动获得授权。**放行意味着该模组能取得明文令牌，RatProtect 无法控制它随后如何使用令牌。**

1. 打开 **IRC 界面 → Functions → RatProtect**。在「访问」查看最近的模组读取，在「拦截」查看其中被拒绝的记录。「白名单」按 **已授权 → 已拦截 → 其他模组** 排序，列出已有授权、被拦截的模组及可核验的本地 JAR。点击一行查看详情（含读取方式、精确调用类与方法名、JAR/程序路径及 SHA-256）。无法确定来源或缺少文件摘要的记录不能用于授权。
2. 核对发布者、下载地址、版本和代码，用可信副本或发布摘要核对完整的 JAR SHA-256。Windows 可用 `Get-FileHash .\mods\example.jar -Algorithm SHA256`，Linux 可用 `sha256sum mods/example.jar`。界面中的摘要只标识文件内容，不能证明发布者身份。
3. 选择「信任此文件」或「撤销授权」。确认按钮等待 0.7 秒后生效，20 秒后对话框失效。授权前再次核验文件。写入成功后，后续读取立即按新规则处理。更新或更换 JAR 后需要重新核验。撤销无法收回已经发给模组的明文。打开、关闭页面都不会停用保护。

也可以手动编辑游戏目录中的 UTF-8 文件 `config/kwrg/ratprotect.allowlist`，每行依次填写 Fabric ID、精确版本、64 位十六进制 JAR SHA-256。下例需要替换整行。不要填入登录令牌。

```text
# 每个已核验的文件单独授权
example_mod 1.2.3 <已核验的64位SHA-256>
```

手动编辑后重启客户端，删除一行可撤销对应授权。文件缺失或不可读时默认拒绝，忽略格式不正确的行。界面写入需要文件系统支持原子替换，写入失败不会新增授权。

## 手动复制

在 **多人游戏 → Token 登录** 界面中提供「复制当前令牌」按钮。请先关闭剪贴板历史和跨设备同步，点击后在二次确认提示等待 0.7 秒，确认自己清楚用途后再点「确认复制」（20 秒后自动失效）。任何有剪贴板权限的程序都可能看到内容。取消或按 Esc 不会复制。

确认时再次检查当前账号、前台窗口、真实鼠标按下与光标位置以及 26.2 的鼠标事件链。单次许可只用于把临时解密的字节交给 GLFW 系统剪贴板，绕开公开令牌访问器，也不在界面输入框中显示明文令牌，不写日志、聊天或访问记录。保护继续生效。

客户端只保留用于比较的临时摘要，不持有待清除的剪贴板文本。30 秒后在客户端线程检查当前内容（包括菜单界面），内容仍匹配才尝试清空。正常退出时也提前尝试。剪贴板没有原子比较并清除接口。客户端停顿、崩溃、系统限制、检查和清除之间的并发写入都可能影响结果。历史记录、同步副本和其他程序已经保存的内容无法收回。

## 凭据在哪里使用

| 位置 | 保护措施 | 何时仍有明文 |
| --- | --- | --- |
| 游戏启动 | 原版选项解析完成后清空传入 `Main` 的标准令牌参数值，移除 Fabric Loader 已解析的 `accessToken` 项 | 启动器、操作系统命令行、JVM 启动信息、选项解析器和更早运行的代码可能仍有副本 |
| `User.accessToken` | 构造时只写空字符串，两个访问器分别检查权限 | 原版认证、多人握手、必要的 Realms 调用和用户明确授权的模组 |
| authlib 9.0.75 的 `MinecraftClient.accessToken` | 原字段只保留空串或匿名客户端的 `null`。由用户和好友服务创建的客户端限制为相关服务调用 | 构造认证请求头时，匿名客户端不添加该请求头 |
| `RealmsClient.sessionId` 和 `FileUpload.sessionId` | 原字段只写空串，在内部请求构造位置按需还原。模组自行构造上传对象时仍检查发起者 | 生成会话 Cookie 时 |
| Kwrg 账号切换 | 独立于上述复制操作。输入框遮蔽显示，禁用复制、剪切和内容朗读，提交或关闭时清空。验证后交给主线程的是已受保护的 `User` | 输入期间和验证请求中。粘贴前已有的系统剪贴板和历史记录不受控制 |

Fabric Loader 0.19 的公开 API 仅返回参数副本。清理使用内部 API，遇到不兼容版本或只读的额外参数会记录固定警告，继续原版启动。这个步骤无法清理所有启动参数来源。

每个受保护的对象分别使用 JDK SunJCE 的 [AES-GCM](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/javax/crypto/Cipher.html)，由 SecureRandom 为每个封装生成独立的 256 位密钥和 96 位随机 nonce，使用 128 位认证标签。密钥、密文、对象绑定和调用规则放在单独的 [Java 模块层](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ModuleLayer.html) 内，类路径上只保留受检查的入口。模组不会把它们写入磁盘，也没有全局令牌表。每次使用后清除代码直接持有的临时字节数组。模块加载或加密失败会阻止相应对象构造，可能导致客户端无法启动，不会退回到明文保存。需要带 SunJCE 的完整 JDK 25 运行环境。

## 决策与通知

- 26.2 使用 `net.minecraft.client.User`。在 `getAccessToken()` 和 `getSessionId()` 方法入口分别判断权限。后者会拼出包含令牌的字符串。拒绝时两者均在还原凭据前返回空字符串。正常调用、反射调用方法和调用这些方法的方法句柄均会进入检查。Kwrg 的 `AccountUtil.getAccessToken()` 不授予调用者额外权限。
- 保留原版启动时创建用户及好友服务、多人握手 `authenticateServer` 和 Realms 的必要调用。只认可对应的实际类、方法及访问器组合。启动时调试日志的会话 ID 参数单独替换为固定占位符。直接调用封装对象或跳过预期调用路径会被拒绝并进入同一审计队列。升级 Minecraft、authlib 或 Loader 后应重新核对上述调用点和字段布局。
- 使用 [StackWalker](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/StackWalker.Option.html) 获取当前线程的实际类。以加载器和类的代码来源匹配唯一的 [Fabric 模组根路径](https://maven.fabricmc.net/docs/fabric-loader-0.19.3/net/fabricmc/loader/api/ModContainer.html)，按进程缓存匹配结果和文件摘要。共享根目录、无法归属的直接调用或归因失败会标为未知并阻止。开发目录可以识别，但不能用 JAR 摘要授权。
- 同一同步调用链上，原版认证助手和白名单模组不能替外层未授权模组取得权限。标准 Fabric tick 事件和 Kwrg 主线程任务分发需核对分发类、注入来源和外层原版帧。其他框架、跨线程调度或改写过的调用路径可能缺少归因证据。例如在 Fabric Client GameTest 模式下，额外包装主循环的 Mixin 会令白名单模组的 tick 读取也被拒绝。
- 受保护入口记录模组相关决定。界面保留本次启动最近 256 条，包含时间、可识别的 ID、版本、JAR SHA-256、读取位置、方式和结果。正常的原版内部认证不生成模组提示。`logs/latest.log` 中的 `[RatProtect]` 只写上述元数据，相同来源、方式、位置和结果每分钟至多一条。每分钟最多记 256 种组合。
- 放行和拦截均加入线程安全的内存队列，进入世界后在 HUD 可见或打开 ChatScreen 时由客户端线程投递。拦截另有 Kwrg 错误通知，默认位于右下角，遵循 HUD 设置。同一来源和决定每分钟最多提示一次，已排队的相同记录不重复。待发队列和一分钟内的去重表各限 64 条，超限省略新提示，投递至少间隔 1.5 秒。这些限制不会放行请求。

| 读取方式 | 可观察证据和处理 |
| --- | --- |
| `DIRECT` | 调用栈能确定直接调用的模组，按完整授权处理 |
| `REFLECTION` | 观察到 JDK 的 `Method.invoke`，优先于它内部使用的方法句柄 |
| `METHOD_HANDLE` | 观察到 JDK 方法句柄调用帧。优化或包装可能改变可见栈帧 |
| `MIXIN` | 通过运行时 `MixinMerged` 元数据识别注入方法。只有唯一的模组根目录能匹配注入类时才归属来源。注入读取不能继承目标类或白名单权限 |
| `UNSAFE` | 仅当受检查调用路径出现真实 JDK Unsafe 读取帧时使用，拒绝放行。直接内存读取通常不会进入此路径 |
| `UNKNOWN` | 缺少可靠的读取方式证据。来源不明的模组请求即使能识别方式也会拒绝 |

## 安全边界

直接读取上表所列原字段只得到占位值。它没有经过受保护的方法，因此**不会自动生成拦截记录**。Java 模块没有向模组开放内部包，普通[深反射](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/reflect/AccessibleObject.html)无法打开私有存储。内部使用私有 record，[OpenJDK 25 的 sun.misc.Unsafe](https://github.com/openjdk/jdk25u/blob/master/src/jdk.unsupported/share/classes/sun/misc/Unsafe.java#L848-L855) 也会拒绝为 record 字段提供这一类偏移量。这只限制了部分访问路径。

**密钥和数据仍在同一 JVM。** 原版和已授权的模组需要明文字符串。Java 字符串、认证请求、网络库或垃圾回收器留下的副本无法保证被及时擦除。拥有同一权限的恶意代码可能改写类、改变调用环境、滥用已获授权的操作或接触正在使用的数据。其他 Mixin、跨线程调度也可能破坏归因。更高权限的 JVM 操作、Unsafe、[JNI](https://docs.oracle.com/en/java/javase/25/docs/specs/jni/functions.html)、原生代码、同一系统账户可访问的进程信息和文件均超出可靠隔离范围。没有提示不能证明令牌没有泄露。

Java 25 [不再支持启用 Security Manager](https://docs.oracle.com/en/java/javase/25/security/security-manager-is-permanently-disabled.html)。同进程 C# 组件不能建立独立权限边界。要让游戏 JVM 完全不接收原始令牌，需要受信任的启动器和独立权限下的认证服务只提供受限操作，同时替换依赖明文的认证流程和模组接口。单独安装本模组不能满足这些条件。没有添加原生组件、驱动、内存扫描或注入工具。不要加载不信任的模组，或在没有真实账号、凭据及共享剪贴板的隔离环境中评估。

## 回归检查

使用 JDK 25 运行 `bash gradlew checkRatProtectAllow checkRatProtectBlock` 或 Windows 下的 `.\gradlew.bat checkRatProtectAllow checkRatProtectBlock`。两项测试也由 `build` 执行。加上 `-Ploader_version=0.19.3` 可复测支持的最低 Loader 版本。

测试在 `build/ratTest/` 下加载打包后的 Kwrg 和两个同显示名的独立测试模组。使用合成用户验证直接调用、反射、方法句柄、注入方法、多账号并发、旧字段占位、模块封装、启动参数清理、授权链、审计及通知队列。Unsafe 检查仅对无敏感数据的测试 record 请求字段偏移，验证 JDK 拒绝，未读写内存。原版异步多人握手使用本地会话替身，authlib 和 Realms 请求只验证构造。测试不登录真实账户，不发送认证或上传请求。测试模组不进入发布 JAR。

`build` 或 `ratProtectOfflineKit` 会生成 `build/distributions/ratprotect-offline-26.2.zip`。解压后根据[离线包说明](../src/ratKit/README.md)使用本机已有的 26.2 游戏库运行 `java -jar RunChecks.jar`。期望看到 `Pinned PASS` 和 `Unapproved PASS`。测试环境在临时目录中创建并清理。不要把测试模组安装到日常游戏目录。此包不自动验证图形界面、真实登录或在线服务器。
