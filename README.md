# Kwrg IRC

![Kwrg IRC 横幅](./docs/banner.png)

![Minecraft](https://img.shields.io/badge/Minecraft-26.2-62B47A?style=flat-square)
![Fabric](https://img.shields.io/badge/Loader-Fabric-DBB98F?style=flat-square)
![Java](https://img.shields.io/badge/Java-25-EA923E?style=flat-square)
[![License: MIT](https://img.shields.io/badge/License-MIT-4C9BD6?style=flat-square)](./LICENSE)
[![Java source lines: 59,445](https://img.shields.io/badge/Code%20lines-59%2C445-8B7EC8?style=flat-square)](./src "Total lines in src/**/*.java, including comments and blank lines")

【[devlog] Skyblock QOL IRC Mod - KwrgIRC 26.1.2】

https://www.bilibili.com/video/BV1Ukxh6NEbi/?share_source=copy_web&vd_source=626a20fc228373f6416c8f5e140c93f0

面向 Hypixel SkyBlock 的 Fabric 客户端模组，提供内置 IRC 聊天、路径点与路线管理，以及可自定义的 GUI 和 HUD。

[English](./README.en.md) · [源码](https://github.com/cow76192/Kwrg-IRC)

## 安装

当前源码对应的运行环境：

| 组件 | 版本 |
| --- | --- |
| Minecraft | 26.2 |
| Java | 25 或更高 |
| Fabric Loader | 0.19.3 或更高 |
| Fabric API | 与 Minecraft 26.2 匹配 |

1. 为 Minecraft 26.2 安装 Fabric Loader。
2. 将 Kwrg 模组 JAR 和对应版本的 Fabric API 放入游戏目录的 `mods/` 文件夹。
3. 启动游戏并进入世界，按 **右 Shift** 或输入 `/irc gui` 打开界面。

模组依赖skyblocker加载repo，兼容skyhanni。
Hypixel Mod API 已随模组打包，无需单独安装。配置、路线、路径点等文件保存在游戏目录下的 `kwrg/` 中。

GUI 绘图、布局、输入和调色盘由随模组打包的 CookieGLib 提供。CookieGLib 的公开入口位于 `me.cookie.cookieGlib`。移植到新版 Minecraft 时，优先检查该包下的 `internal`、`cookieglib.client.mixins.json`、`cookieglib.classtweaker` 及 `assets/cookieglib/shaders`。

## 主要功能

### RatProtect 登录令牌保护

打开 IRC 界面 → Functions → RatProtect，可查看本次启动的访问和拦截记录，核对模组 ID、版本和 JAR SHA-256 后授权或撤销。默认拒绝未授权及来源不明的令牌读取。受保护的原字段只保留占位值。多人游戏中可单独确认复制当前令牌，30 秒后尝试清除仍匹配的剪贴板内容。已授权模组和能读取剪贴板的程序可能取得明文。同一 JVM 无法完全隔离恶意代码。详见[配置、边界与离线复测](docs/ratprotect.md)。

### IRC 聊天

- 公共大厅与自定义频道，可管理监听频道和发言目标。
- 自定义称号、名字样式、消息样式与消息提示音。
- 在线玩家列表、关注玩家提醒和打字状态。
- 远程发送图腾效果
- 支持 `:skull:`、`:joy:` 等表情短码。
- 分享配置、样式和私聊频道邀请。
- `chatSuffix`：为 IRC 消息添加自定义前缀与后缀，可跟随消息样式并使用预设后缀；开启公屏同步后，公屏聊天与 `/ac`、`/pc` 等频道命令也会附加前后缀（公屏不保留颜色）。

IRC 使用项目自建服务和基于 TCP 的 JSON 协议；聊天与玩家外观同步需要连接该服务。

### 路径点与路线

- 独立的waypoint和route编辑屏幕
- 管理多组路径点，按 SkyBlock 岛屿设置显示范围。
- 创建、编辑路线，并在世界中显示节点和连线。
- 内置 Kuudra 珍珠路线。
- 识别聊天中的坐标，通过消息按钮显示临时路径点与自动寻路。
- 开启快速编辑后，使用 **Alt + 左键点击方块** 添加路线节点。

### 界面与 HUD

- 径向菜单、模块设置面板、自定义主题色、透明度和 GUI 缩放。
- 自定义gui主界面背景模糊
- 灵动岛 HUD，可显示 FPS、延迟、TPS、内存和硬件状态。
- 自定义 Tab 面板和记分板样式。
- HUD 布局编辑器，支持拖动、磁吸和位置重置。
- 加载本地 TTF / OTF 字体，无需重启游戏。
- 背包显示 HUD：常驻显示背包物品，可调背景与槽位透明度、快捷栏、槽位背景格、跟随 GUI 配色、空背包隐藏、间距与圆角，并可在 HUD 编辑器中调整位置与缩放。
- 玩家模型 HUD：在屏幕上渲染自己的角色模型，支持独立透明度与大小，模型会跟随视角转动。

### 标题界面

- 3D 主菜单：在传送门场景中浏览服务器与单人存档，可直接连接或进入。
- 连接服务器时播放传送过渡，并提供取消连接与返回服务器列表按钮。
- 自定义按钮样式与悬停动效，可在原版主菜单与 3D 主菜单之间切换，并设置启动时默认显示哪一套。
- 自定义启动加载画面。

### 玩家显示

- 自定义静态或动画披风、模型缩放、按部位隐藏盔甲。
- IRC 玩家发光与颜色设置。
- 昵称与 Hypixel Rank 的本地显示修改。
- `antiNick`：开启后扫描当前 Hypixel 大厅、切服及新玩家，依据 UUID 和皮肤资料提示疑似 nick；悬停提示查看依据。使用非预设皮肤时显示未证实的皮肤来源账号候选，无法保证还原本人。命令：`/irc functions antiNick [true|false|scan]`。
- 玩家查找、队伍自动追踪与屏幕雷达。

披风、模型缩放等外观设置可通过 IRC 同步给使用该模组的玩家；昵称与 Rank 伪装仅影响本地显示。

### 辅助性外挂

- `ESP`：为玩家、怪物、动物与其他实体绘制描边与半透明填充，可分类开关、隐藏指定类别并设置颜色；“其他”同时覆盖箱子。
- `gemstoneESP`：标记水晶矿洞中的宝石方块，可调 16–128 格检测距离、不透明度，并按 Ruby、Amber、Jade、Jasper、Amethyst、Topaz 过滤。
- `wormLavaESP`：标记蓝宝石区域 Y ≥ 64 的流动岩浆，可调颜色与不透明度。
- `Glacite Adventurer`：在 Glacite 矿洞中按盔甲颜色标记 Adventurer 盔甲架，附带标签与路径点；开启后 ESP 只保留怪物与动物。
- `AutoHarp`：自动完成 Harp 小游戏，跟随音符列自动点击，可调基准延迟与抖动延迟。
- `experiments`：自动完成实验桌的 Chronomatron 与 Ultrasequencer，可调点击基准延迟与随机波动。
- `danceroom`：在舞厅按节拍自动完成移动、潜行、跳跃与挥拳序列，可调起跳/挥拳提前 Tick、免修正死区与旋转方向。
- `AutoPurchasePass`：检测到 `Click to buy a new pass` 时自动点击购买新通行证，6 秒冷却。
- `refill`：按物品维持背包数量，逐条设置目标数量、自动间隔、快捷键与生效岛屿，并可设置全局 `/gfs` 冷却；命令 `/irc functions refill`，自动模式需要 skyblock-repo-cache。
- `freecam`：分离摄像机自由飞行，可调移动速度（1–100 格/秒），按住 Ctrl 临时加速；命令 `/irc functions freecam [true|false]`。

### 窗口投影

- `window`：把其他桌面窗口投影到世界中，可调大小、距离、偏移、跟随摄像机、隔墙显示与曲面屏；开启原生输入后，右键或 Alt+G 接管窗口操作。仅支持 Windows x64。

### DEBUG
- 连接与断开 IRC 服务，测量当前连接延迟。
- 开关 GUI 背景模糊，并调整模糊质量与半径。
- 限制 GUI 帧率，降低打开界面时的资源占用。
- 调节寻路启发式权重，在搜索速度与路径质量之间取舍。
- 调节灵动岛的抗锯齿强度。
- 清理物品索引缓存、重载物品仓库、清空披风缓存。
- 设置启动时进入 3D 主菜单还是原版主菜单，以及其他界面是否沿用自定义按钮。

## 常用操作

### 开始聊天

| 命令 | 说明 |
| --- | --- |
| `/chat irc` | 进入 IRC 聊天模式，后续普通聊天输入发送到 IRC |
| `/ic <消息>` | 向当前 IRC 发言目标发送一条消息 |
| `/icall <消息>` | 向公共大厅发送一条消息 |
| `/ci all` | 切换到公共大厅发言 |
| `/ci channel <名称>` | 加入并切换到指定频道发言 |
| `/irc online` | 查看 IRC 在线玩家 |
| `/irc coords` | 发送当前位置、岛屿与服务器信息 |

在 Hypixel 上可使用 `/chat all` 等其他 `/chat` 命令退出 IRC 聊天模式，切回游戏聊天。

### 界面与设置

| 命令 | 说明 |
| --- | --- |
| `/irc` | 查看命令帮助 |
| `/irc gui` | 打开主界面，默认快捷键为右 Shift |
| `/irc hudeditor` | 打开 HUD 布局编辑器 |
| `/irc rank <称号>` | 设置 IRC 称号 |
| `/irc nameStyle <样式>` | 设置名字样式 |
| `/irc messageStyle <样式>` | 设置消息样式 |
| `/irc important [玩家名]` | 管理关注玩家 |
| `/irc config create <名称>` | 新建配置档案 |
| `/irc config load <名称>` | 加载配置档案 |
| `/irc config save` | 保存当前配置档案 |
| `/irc share open` | 打开分享界面 |
| `/irc debug connect` | 连接 IRC |
| `/irc debug disconnect` | 断开 IRC |
| `/irc debug ping` | 查看 IRC 延迟 |

### 编辑路线

以下命令操作当前选中的路线，节点索引从 **1** 开始。

| 命令 | 说明 |
| --- | --- |
| `/route show` | 列出当前路线的节点 |
| `/route add <名称> [x y z]` | 在末尾添加节点，省略坐标时使用当前位置 |
| `/route ins <名称> <前索引> <后索引>` | 在两个相邻节点之间插入当前位置 |
| `/route del <索引>` | 删除指定节点 |
| `/irc routeEdit [true\|false]` | 切换或指定快速编辑状态 |

### 功能命令

| 命令 | 说明 |
| --- | --- |
| `/irc functions freecam [true\|false]` | 开关自由视角，省略参数时切换 |
| `/irc functions refill` | 打开自动补货界面 |
| `/irc functions antiNick [true\|false\|scan]` | 开关 antiNick 或立即扫描 |
| `/irc functions hideArmor [head\|chest\|legs\|feet] [true\|false]` | 隐藏全部或指定部位的盔甲，省略参数时查看状态 |
| `/irc functions glowColor [颜色]` | 设置或查看 IRC 玩家发光颜色 |
| `/irc play <玩家名> <物品ID>` | 向指定玩家发送图腾动画效果 |
| `/irc waypoint chat <x> <y> <z> <标签>` | 根据聊天坐标创建临时路径点 |

## 本地文件

以下路径均相对于游戏目录。部分文件或目录会在首次使用相应功能时生成。

| 路径 | 内容 |
| --- | --- |
| `config/kwrg/ratprotect.allowlist` | RatProtect 本地白名单，界面修改立即生效，手动编辑后需重启 |
| `kwrg/config.json` | 当前配置档案的选择信息 |
| `kwrg/<配置名>.json` | 各配置档案的设置 |
| `kwrg/routes/` | 路线文件 |
| `kwrg/wayPoints/` | 路径点集 |
| `kwrg/font/` | 自定义 TTF / OTF 字体 |
| `kwrg/capes/cache/` | 披风缓存 |

路线和路径点文件保存前会检查磁盘内容；发现外部修改时会提示，避免直接覆盖。

## 从源码构建

需要 **JDK 25**。

Windows（PowerShell）：

```powershell
.\gradlew.bat build
```

Linux / macOS：

```bash
./gradlew build
```

构建产物位于 `build/libs/`。安装时使用不带 `-sources` 后缀的模组 JAR。

## 作者与许可

- 项目作者：cow76192、2vnailong88。
- 模组元数据署名：Grwk、Kwrg。
- 本项目采用 [MIT License](./LICENSE)。

## 另外
RELEASE里的并非模组本体，而是由kwrg反混淆的，由pgsmzzz基于此开发的iq-supporter-deobf和iqextra，供使用

【下载前请为仓库点击星星，转载请标明出处不然死妈】- 2026/11/14
