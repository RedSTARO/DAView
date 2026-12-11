# DAView

一个自托管的媒体库应用：扫描 WebDAV 上的影视目录，在本地生成刮削数据库，
记录播放进度与音轨 / 字幕选择。桌面端在应用内直接播放（libmpv，支持 NVIDIA
RTX Video Super Resolution 与 RTX Video HDR），也可以把播放交给 PotPlayer 等
外置播放器——那种情况下仍然把进度记回来。

技术栈：**Kotlin Multiplatform + Compose Multiplatform + Material 3 Expressive**。
桌面端与 Android 端各自跑一份 core，设备之间只通过存储上的同步文件和刮削日志对齐。
首页采用影视播放器式的推荐位、继续观看与海报栏设计，见 [Material 3 Expressive 界面说明](<docs/MATERIAL-EXPRESSIVE.md>)。

DAView 自有代码采用 **GNU GPL v3 或更新版本（SPDX: `GPL-3.0-or-later`）**，
全文见 [LICENSE](LICENSE)。这允许使用、研究、修改和再分发；再分发时须遵守许可证的
源码提供、许可声明等条件。项目不提供担保。第三方代码及库保留各自的许可证，
包括 `ffmpeg-decoder` 中的 Apache-2.0、LGPL 和其他许可声明；项目许可证不替代这些声明。

Copyright (C) 2026 DAView contributors.

This program is free software: you can redistribute it and/or modify it under
the terms of the GNU General Public License as published by the Free Software
Foundation, either version 3 of the License, or (at your option) any later version.
This program is distributed without any warranty; see [LICENSE](LICENSE).

```
每个应用自己跑一份 core，进程内直接调用，不经过 socket
┌──────────────────────────────────────┐   WebDAV / CDN 直链
│ 桌面端 / Android                      │ ──────────────────▶ 存储
│  UI ──直接调用──▶ core                │                      │
│            扫描 · 刮削 · SQLite        │                      │
└──────────────────────────────────────┘                      │
              ▲                                               │
              └─── 观看进度 / 媒体库定义 / 手动指定 / 刮削结果 ◀─┘
                   （存储上的同步文件与刮削日志）
```

唯一还会监听端口的是播放用的字节管道：`127.0.0.1` + 临时端口，开始播放那一刻才起，
播完就关。内置播放器也读它——这样 CDN 直链在片子放到一半过期时可以重新解析
（见「外置播放器的进度同步是怎么做的」）。

> 网页端已经移除：它是唯一必须有一台服务器才能活的形态。

跨设备的状态一致由 WebDAV 上的同步文件解决（见「跨端同步」），而不是靠共用服务器。

## 为什么每台设备各跑一份 core

针对 `webdav.123pan.cn` 的实测结论决定了能做什么、不能做什么：

| 实测 | 结果 | 影响 |
| --- | --- | --- |
| `MKCOL` / `PUT` / `DELETE` | 曾经 `403`；2026-09-09 复测为 `PUT 201` / `DELETE 204`。两次的 `Allow:` 头都没列 `PUT` | 可写与否会变，且不能从 `Allow:` 读出来；同步开关先试写一次再决定 |
| `GET` 文件 | `302` 跳转到签名 CDN 直链，支持 `Range`，`Access-Control-Allow-Origin: *`，有效期约 76 小时，且**不绑定 IP** | 播放可以直连 CDN，字节不必经过任何中间层 |
| 浏览器跨域 `PROPFIND` | 预检返回 `401`，无任何 `Access-Control-Allow-*` | 浏览器**不可能**直连 WebDAV。网页端因此必须有一台常驻服务器，这也是它被移除的原因 |

原生端没有这个限制：Android 和桌面都是原生 HTTP 客户端，直连 WebDAV 没有跨域一说。
所以每台设备自己扫描、自己存库，谁也不依赖谁开着。刮削结果在设备之间共享，一台设备刮削过的条目别的设备不用再问刮削源，
但没有别的设备时它也能自己刮削。

## 功能

**媒体库**
- 浏览 WebDAV 目录树，把任意子目录指定为「电影 / 电视剧 / 番剧 / 其他」媒体库
- Emby / Jellyfin 命名约定：`片名 (年份)/Season 01/片名 - S01E01.mkv`
- 识别外挂字幕的语言与标记：`.zh-Hans.default.ass`、`.zh-Hant.ass`、`.zh-Hans.ja.ass`（双语）
- 跳过 `.url`、`Thumbs.db`、`sample`/`trailer` 等噪音文件
- 季目录里的 `SPs/`、`Extras/`、`CDs/` 之类的子目录会被下钻一层，里面的**视频**
  挂到该剧的「特别篇」（第 0 季）而不是混进正片列表；原声带那类目录里全是音频，
  `isVideoFile` 本来就不收，所以它们自然进不来
- 剧集目录里嵌套的 `片名 (年份)` 电影目录（如 `iPartment (2009)/iPartment The Movie (2018)`）
  会被识别成挂在该剧下的「相关影片」，而不是硬塞进某一季

**刮削**
- 可插拔的元数据源：**TMDB**、**TheTVDB v4**、**bangumi.tv**，每个媒体库可自定义顺序
- 年份相差超过 1 年的候选会被直接排除（否则同名的不同作品会互相匹配）
- 结果写入本地 SQLite；HTTP 响应带缓存，重复扫描不会反复打 API
- 图片下载后缓存到磁盘，界面直接读缓存文件，API Key 不出本机
- 刮错了可以手动指定条目 id（见下节），指定后会被钉住，重新扫描也不会被覆盖回去
- **主来源没匹配上时，退而用次级来源**：所有源都严格匹配失败后，会取排名最高、年份不冲突的
  候选顶上，而不是把条目空着。这种条目在详情页标为「次级来源顶替（未可靠匹配，建议核对）」。
- **三种扫描方式**（媒体库卡片上的刷新按钮）：扫描新增文件 / **仅刮削未刮削的条目**
  （跳过文件遍历与容器探测，实测 5 秒完成）/ 重新刮削全部
- **「扫描新增文件」按层级来**：先读根目录，把没见过的目录（新影视）逐个读出、写入并**立刻刮削**，
  新片的海报不用等整个网盘走完；然后逐个检查已有目录里有没有新的季和分集，有新集的剧会重新拉一次
  分集列表（绕过一周的响应缓存），新集才有标题而不是文件名；最后移除网盘上已经不在的条目。
  比较是按目录做的：某个目录的一次请求失败只会让它保持原样，不会被当成已删除；根目录列出来是空的
  时候也不删任何东西
- 没变的文件保留已探测的音轨和字幕轨；即使文件名和大小没变，文件修改时间变了也会重新探测。
- **「最近添加」按扫描发现的先后排**：扫描器给每个目录盖一个递增的时间戳，同一次扫描里后读到的排前面；
  同一个目录里的分集按季号、集号取最大的那一集代表这部剧，不再按 id（哈希）随机取。
  媒体库页按「最近添加」排序时，一部剧的时间取它最新一集的，刚收到新集的剧会排到前面
- **启动时检查媒体库变化**（设置 → 媒体库，默认开）：在后台列出文件，把每个视频的修改时间与上次记录比较。
  新增的视频即使日期很早也会入库；同一路径的日期变了会更新影片或分集信息，没变的不重复刮削。
  网盘不提供有效修改时间时，用 ETag 和文件大小判断。升级后首次检查会记录已有文件的日期，不会因此重刮整个库。
  没有变化时不提示；手动扫描仍可补全未匹配的作品或重新刮削全部。
- **刮削状态显示在详情页**：自动匹配 / 次级来源顶替 / 手动指定 / 所有来源都没有匹配 / 尚未刮削，
  并列出各来源的 id。

**合并重复条目**
- 同一部剧被扫成两条是常事：两个文件夹、番剧库和电视剧库各一份、或者只有大小写不同的目录名
  （参考网盘里就有 `/Ani/SCHOOL-LIVE! (2015)` 和 `/Ani/School-Live! (2015)`）
- 详情页的合并按钮把重复项并进当前条目：它们的季与分集移过来，自己不再单独出现
- 重复项的记录**保留**而不是删除，所以随时可以拆分；扫描器每次重建目录树之后会自动重新应用合并
- 拆分按路径前缀把子项还回去，比较是**区分大小写**的——SQLite 的 `LIKE` 不区分 ASCII 大小写，
  用它会把目标自己的分集也一起还走

**容器解析（不依赖 ffmpeg）**
- Matroska：读 EBML 头得到时长、内封音轨 / 字幕轨、编码、语言、默认 / 强制标记
- MP4/MOV：读 `moov` 得到时长与轨道（`moov` 在文件尾部时会按 box 链跳读，不会下载整个文件）
- Matroska 的 `Cues` 索引会被解析成「时间 ↔ 字节」映射，用于推算外置播放器的进度

**播放**
- Android：Media3 / ExoPlayer 内置播放器。手势：单击呼出控件、左右两侧双击 ±10 秒、中间双击暂停、
  横向拖动快进快退、左半边上下拖亮度、右半边上下拖音量、长按 2 倍速；另有缓冲指示、上一集 / 下一集、
  锁屏防误触、锁定横屏、画中画、倍速
- Android 折叠屏：未选中内容或空间不足时用单栏；空间够时选中条目可并排查看列表和详情。桌面半开且两侧都放得下时，上屏播放、下屏控制。见[折叠屏适配与验收](<docs/ANDROID-FOLDABLE.md>)。
- 桌面：**应用内直接播放**，引擎是 libmpv；找不到 libmpv 时退回外置播放器
  （PotPlayer / VLC / mpv / IINA，自动探测安装路径），随时也可以手动选外置
- 桌面 + NVIDIA：**RTX Video Super Resolution** 与 **RTX Video HDR**
  （见「桌面端的应用内播放」）
- 音轨与字幕：可以设首选语言；同一部剧里上一集选过的轨道（包括「关闭字幕」）下一集沿用
- 播放中可以从本机加载一个字幕文件（ASS / SSA / SRT / VTT，只对这一次播放有效）
- MKV 的章节在第一次播放时读出并存下；播放器里有章节列表，发布组把片头标成章节
  （`OP`、`Opening`、`片头`…）时出现「跳过片头」
- 断点续播、已看标记（超过 90% 自动标记已看）、收藏、继续观看 / 接下来 / 最近添加
- 一集播完后倒数 8 秒接着播下一集，可以取消；连续自动播了 3 集没人碰，会停下来问一次
- Android 上扫描跑在前台服务里，通知栏带进度与「取消」——否则切到别的应用，
  进程一被回收，扫描就静默死了
- 剧集 / 季 / 单集的详情页都显示观看状态，并且都能手动标记已看 / 未看。
  剧集和季自己没有可播放的内容，所以它们的状态**由下面的分集算出来**
  （`已看 3 / 12 集`），标记它们等于标记其下的全部分集——不另存一份可能和分集打架的标记。

**离线下载**
- 单集、整季、整部剧都能下载到本机：详情页的下载按钮、卡片的右键 / 长按菜单、媒体库页的多选。
  整季 / 整部会先算一遍还差多少集、多少 GB 再问一次，已经在本机的分集不重复下
- **外挂字幕跟着视频一起下**。字幕在网盘上是独立的文件，只下视频等于离线时没有字幕；
  所以一次下载 = 视频 + 扫描时找到的每一个外挂字幕（包括 `Subs/` 目录里的），字幕落在视频旁边、
  沿用网盘上的文件名，外置播放器打开文件夹也能自动挂上。海报与背景图同时进图片缓存，
  详情页离线也有图
- 某个字幕下不下来（比如网盘上已经没了）不会拖累视频：视频照常完成，列表里标「1 个字幕未能下载」，
  下次再点下载只补字幕
- 播放、探测容器、读章节与 Cues 都先看本机有没有：下载完成后播这一集不发任何网络请求，
  外置播放器的进度推算照常工作
- **断点续传**：传输写到 `.part` 文件、最后一字节才改回真名，进程被杀、断网、切到移动数据都只损失
  当前块；应用下次启动会把上次没做完的队列接着做（旧版本只下了视频的记录也会自动补字幕）
- 文件按网盘目录结构落盘：`<下载目录>/Ani/Bocchi the Rock! (2022)/Season 01/…`，文件名对 Windows
  不合法的字符会被替换
- 桌面：可以改下载目录（之后的下载放新目录，已有的留在原处照常播）、在资源管理器 / Finder 里定位文件
- Android：前台服务加通知栏进度（通知上可以「全部取消」）；默认**仅在 Wi-Fi 下下载**，用移动数据时
  排队等着、连上 Wi-Fi 从中断处继续；文件放在应用自己的存储空间，卸载即清除
- 一次只传一个：两个下载共用同一条带宽，总时间一样，但顺序传第一集能更早看
- 下载只属于这台设备，不进同步文件

## 刮错了怎么办

自动匹配一定会错一部分：同名不同作、文件夹里没写年份、源站把重制版排在前面。
与其把阈值调到「永远正确」，不如留一个手动出口。

条目页的铅笔按钮打开「手动指定刮削条目」：

1. 选刮削源。只列出这台设备上真正可用的：TMDB / TheTVDB 要 API Key，bangumi.tv 不用
2. 直接填该站点的条目 id —— TMDB 是 `themoviedb.org/tv/<id>` 里的数字，bangumi 是 `bgm.tv/subject/<id>`
3. 不知道 id 就用下面的搜索框，点候选项即可指定。搜索框默认填的是**文件夹解析出来的原名**，
   不是刮错之后的名字；这里的搜索也**不走**自动匹配那套年份过滤与相似度阈值，结果原样列出。
   片名可以改——bangumi.tv 对英文片名的搜索很差，换成中文或日文往往一次就中

指定之后：

- 上一个匹配写进去的字段（简介、类型、演职人员、评分、海报、背景图）先清空再写，
  不会出现「标题对了但演员还是上一部的」
- 剧集的分集标题先退回文件名，再按新条目重写一遍
- `items.locked_provider` 记下这次选择。以后再刮削这个条目时只按已有 id 取数据，
  **任何源都不再搜索**——搜索正是当初匹配错的原因
- 重新扫描不会覆盖它。扫描器改用一条只更新「文件相关列」的 upsert，已经刮削过的条目，
  标题 / 海报 / provider id 一律保留（`Repository.UPSERT_SCANNED_ITEM`）

对应的入口在 `MediaFacade`（进程内直接调用，没有 HTTP）：

| 方法 | 作用 |
| --- | --- |
| `identifyContext` | 文件夹原名、可用刮削源、当前钉住的 id |
| `identifySearch` | 按源、片名、年份取原始候选，不过滤 |
| `identify` | 钉住一个 `provider` + `providerId` 并重建元数据 |
| `unpin` | 解除钉住，按文件夹名重新匹配；手动编辑过的字段保留 |

## 备份与迁移

换机器时要带走的东西：应用设置、媒体库定义、观看进度，以及手动指定的刮削条目——它们在文件里
单独成段，不依赖刮削数据。刮削数据本身可选：不带的话文件只有几十 KB，代价是新设备要重新扫描一遍。

「设置 → 同步与备份 → 备份与迁移」里是「导出…」和「导入…」，两个勾选项控制「包含元数据」与「包含凭据」：

1. 在旧设备上点「导出…」，在系统的保存对话框里选位置，得到 `daview-backup-<时间>.json`
2. 在新设备上点「导入…」，用系统文件选择器选中它。应用先列出这份备份里有什么
   （媒体库、观看记录、手动指定、元数据各多少条，含不含设置和凭据），确认之后才写入

导出和导入走的都是平台自己的文件对话框（Android 的 SAF、桌面的系统对话框），而不是「把文件放进数据目录」——
**Android 的数据目录在 `filesDir` 下，用户根本放不进东西**。

应用里没有服务端，所以备份没有 HTTP 接口，也没有命令行入口；代码上的入口是
`MediaFacade.backupChunks`（流式导出）与 `MediaFacade.importBackup`。

几个约束：

- **凭据默认不导出**。WebDAV 账号、密码、TMDB / TheTVDB / bangumi 的 Key 只有
  `secrets=true` 时才写进文件——那是一个要在机器之间搬运的明文文件。
  账号和密码一样算凭据（这个网盘的账号就是手机号）。
- **导入时空的凭据表示「保留目标机器已有的」**，所以不含凭据的备份不会把新机器上
  已经填好的 Key 清掉。
- **手动导入以文件为准**。文件里的观看记录会覆盖本机同一条目的记录，不按时间合并——按时间合并是同步的规则；
  本机删除过的媒体库会随导入恢复。
- 导出是**流式**写出的：3246 个条目 4.1 MB，一次只在内存里持有一页，手机上也不会撑爆。
- 条目 id 是 `SHA-1(库 id + 路径)`，所以只要库定义一起带过去，观看进度就能重新对上。
  只导设置和进度、不导刮削数据也可以，代价是新机器要重新扫描一遍。

## 自动更新

每台设备自己检查、自己下载、自己装，没有服务器参与。

- **版本从哪来**：CI 给每个包传 `-PdaviewVersion=<标签或 git describe>` 和
  `-PdaviewPackageVersion=<MAJOR.MINOR.提交数>`，Gradle 据此生成 `BuildInfo.kt`
  （`composeApp/build/generated/daview/`，不进 git）。以前版本是个常量，每个包都说自己是 1.0.0，没法比。
  Android 的 `versionCode` 也取提交数，所以新包一定装得上旧包。
- **更新目标是 CI 出的包**：每次推送 master，`publish-ci` job 把签名 APK 和三个桌面包放到一个固定标签
  `ci` 的滚动预发布上（workflow artifacts 要 token 才能下载，应用没有），
  并用 `scripts/update-manifest.py` 生成 `update.json`（版本、安装包版本、发布页、最近几条提交、
  每个平台的下载地址 / SHA-256 / 大小），推到仓库的 **`updates` 孤儿分支**。发布前先确认这次运行仍是
  master 的最新提交、线上清单还不是这个版本，重跑旧运行不会把渠道退回去；新包传完才切换清单，清理时保留
  本次和上一份清单引用的包，已经读到上一份清单的客户端还要从那里下载。打 `v*` 标签的正式发布走同一套，
  只是包挂在那个标签自己的 Release 上。应用默认从
  `https://raw.githubusercontent.com/RedSTARO/DAView/updates/update.json` 读清单——放单独的分支而不是
  master，是因为往 master 提交会再触发一次整个 workflow；推 `ci` 标签和 `updates` 分支都不会触发。
  解析版本时只看 `v*` 标签，`ci` 标签不算。
- **比较的是安装包版本**（`MAJOR.MINOR.PATCH`，逐段比），不是标签；任一边解析不出来就不算有更新，
  宁可不提示也不把新版本换成旧的。下载完先核对 SHA-256，不符的文件不会交给安装程序；清单里没给
  SHA-256 的包不下载，比清单写的更大的响应会被中止。
- **各平台怎么装**：Windows 校验完 MSI 后起一段隐藏的 PowerShell（等 2 秒 → `msiexec /passive` →
  重新启动 `DAView.exe`；安装失败或被取消也会把应用带回来），它一起来应用就退出，因为安装程序换不掉正在运行的文件。
  脚本以 `-EncodedCommand` 传入，路径不出现在任何命令行上——以前的批处理文件在路径含 `&`、`^` 时根本不会执行；Android 通过 FileProvider
  把 APK 交给系统安装器（第一次会要求允许本应用安装应用）；Linux / macOS 下载后交给系统打开 `.deb` / `.dmg`，
  剩下的由人完成。
- **设置 → 通用 → 更新**：「检查更新」、「启动时自动检查更新」（默认开，只在有新版本时提示一句）、
  清单地址（留空用默认）、GitHub 镜像前缀（可选，加在清单和安装包地址前面）。有新版本时设置页顶部出现卡片：
  更新日志、下载进度、安装、发布页。
- **调试包不检查**：debug APK 用的是另一把签名，发布版装不到它上面，所以它既不自动检查也不提供安装。

## 跨端同步

没有第二台服务器可以商量，所以设备之间通过它们本来就共用的那块存储达成一致：把状态写成
WebDAV 上的一个文件，别的设备读回来合并。

「设置 → 同步与备份 → 跨端同步」里开关 + 指定路径。同步文件里放的是**设置、媒体库定义、观看进度、
手动指定的刮削条目**，以及每台设备刮削日志的位置。刮削结果本身不在里面，带上会让每次上传从 1.5 KB 变成 4 MB，
它走单独的增量日志（见下面「刮削数据的同步」）。手动指定留在同步文件里：别的设备读刮削结果之前必须先知道它。

代码上的入口是 `MediaFacade.syncSettings` / `updateSyncSettings` / `syncOnStartup` / `syncUpload` / `syncPull`；没有 HTTP 接口。

几个必须知道的点：

- **能不能写只能靠试**。这个网关的 `OPTIONS` 响应里**永远没有 `PUT`**，哪怕它接受 PUT。
  所以「启用」这个动作本身就是一次真实上传：成功才留在开启状态，被拒绝（403）就自动关回去
  并显示「这个 WebDAV 不允许写入，无法同步」。不要去读 `Allow` 头判断。
- **合并规则是按行取新**。`user_data.updated_at` 谁大听谁的，不做三方合并。
  两台设备同时看同一集时，后写的那次覆盖前一次。
- **启动时优先同步进度**。已启用跨端同步时，每次应用进程启动都会立即拉取并合并，
  不受上次拉取时间和同步间隔限制。同步在后台进行，页面先恢复上次保存的首页快照，
  同时刷新本地数据库；首次运行或缓存损坏时从数据库加载。合并完成后
  自动更新首页和当前页面，保留导航、筛选和滚动位置，不中断正在播放的内容；没有合并到任何行时不刷新。
  启动拉取的网络请求（含 DNS 解析）最多等待 10 秒，失败时提示并保留本地进度，后台按原有间隔重试；
  之后的拉取和上传分别最多 60 秒、180 秒。
  启动扫描等待这次同步尝试完成，优先让进度同步使用网络。这段时间里开始播放会先等它结束
  （「正在准备播放」），否则会从合并前的旧进度续播，并把旧进度当作最新的写回各设备；
  「每次询问」也在它结束后按数据库里的进度提问。
  同一进程内重建窗口或 Android Activity 不会重复执行启动拉取，也不会再次提示或处理那次的结果；
  同步关闭时直接加载本地媒体库。
- **首页缓存**位于数据目录的 `cache/home-v1.json`。本地 core 打开后，有效快照可先显示媒体库入口和
  首页各行，无需等整组首页查询返回。后台读取成功后原位更新页面并保存快照；读取失败保留已显示内容。
  快照仅用于展示，可能暂时显示上次刷新时的进度，不会回写数据库或参与同步合并。首次升级需成功加载
  一次首页才能生成快照。HTTP 客户端按需初始化，读取本地数据和已缓存图片不再提前初始化 TLS。
- **媒体库定义也按修改时间取新，设置不随同步走**。每个媒体库带一个 `updatedAt`——人在某台设备上
  新建或修改它的时刻，扫描不动它。两边不一样时新的那份赢，一样时各自保持原样；本机上次扫描的时间
  不会被别的设备覆盖。同步文件里仍然写着设置，但拉取时不应用：设置没有时间戳，应用的话每次拉取都会把
  刚改的元数据语言改回文件里的旧值。手动导入备份时设置照常写入。
- **上传前一定先读回来合并**。`PUT` 替换的是整个文件，而这个网关没有条件写（没有 `If-Match`），
  所以直接上传本机状态会把另一台设备写进去的行整片抹掉。读不回来时**不上传**——
  文件读回来了但解析或合并失败时也保留云端文件，跳过上传。
- **自动上传和自动拉取都有**。每分钟一个 tick：拉取按上传间隔的一半跑，
  上传的条件是「同步内容的指纹变了」且距上次上传超过设定间隔。指纹是观看状态、媒体库定义、手动指定
  三张表通过插入、更新和删除触发器维护的事务内修订号，所以写进度、改媒体库的地方都不需要额外通知同步模块。
  只写不读的设备永远学不到别人看了什么，所以拉取不能只挂在那个手动按钮上。存储连不上时，拉取按间隔重试，
  不是每分钟一次。
- **只写自己的文件**。上传路径由用户指定，刮削日志放在它旁边的 `<路径>.metadata/` 目录（默认 `/daview-sync.metadata/`），
  除此以外不碰存储上的任何东西。
- **库 id 由路径推导**（`SHA-1` 前 12 位，忽略首尾斜杠与大小写），不是随机的。
  两台设备各自把同一个目录添加成媒体库，必须自己算出同一个 id——item id 是
  `SHA-1(库 id + 路径)`，库 id 不同则每一条观看记录都对不上，同步文件里还会出现两个一模一样的库。

  > **升级注意**：这个规则改之前建的库拿的是随机 id，不会自动变。要让两台设备对上，
  > 需要把库删掉重新添加、重新扫描——现有的观看进度、收藏与手动指定会随之丢失。
  > 想留就先在「设置 → 备份与迁移」里导出一份。
- 凭据不进同步文件。把 WebDAV 密码写到需要该密码才能读的地方没有意义。

### 刮削数据的同步

一台设备刮削过的条目，别的设备不用再问刮削源，也不需要 API Key。默认开启，开关是「同步刮削数据」。

传输是**增量**的，改一行就传一行：

- **每台设备写自己的日志，别人只读**。一次发布是一个新文件（段），里面只有上次发布之后变化的行。段写好就不再改，
  所以发布不用先读，两台设备同时发布也互相覆盖不到。这个网关没有条件写，只有这样才不怕并发。
- **同步文件当索引**。它记着每台设备的日志写到第几段，拉取时本来就要读它，所以没有新内容时不多发任何请求；
  有新内容时只下载自己没读过的段。
- **哪些行要传，是逐行记的**。`items.published_at` 记着这一行已经发出去的时间戳，和 `scraped_at` 不一致就是待发布。
  从别的设备收到的行不会被发回去；重新刮削时内容没变的行不改时间戳，所以「重新刮削全部」也只传真正变了的行，
  一部剧多了一集只传这一集。
- **压缩**。每发布 16 段，设备把自己的日志合并成一个基线文件，只留自己仍是最新版本的行。新设备读基线加之后的段，
  不用回放全部历史；已经跟上的设备不读基线。上一轮基线和它覆盖的段随后删除，落后太多的设备改读新基线。

合并和其它同步内容一样按行取新（比较 `scraped_at`），不做三方合并，多出来的规则都是为了人的决定：

- **手动指定优先于任何刮削**：和手动指定不符的行再新也不要，符合的行再旧也会替换本机的错误匹配。解除指定之前的行不再生效。
- **手写的字段随行一起同步**，到了别的设备同样不会被自动刮削覆盖。升级时已有的手写字段时间戳被抬到当前时间，
  保证第一次合并时不被别的设备的自动刮削盖掉。
- **手动选的图片不同步**。它是这台设备上的一个文件，路径也不离开本机；别的设备保留自己的图，本机的图也不会被同步的行替换。

几个必须知道的点：

- **扫描仍然是每台设备自己的事**。条目存在与否、文件路径、音轨都由本机扫描决定，日志里只有刮削写的字段。
  行比条目先到时存在 `metadata_held` 里，扫描建出条目时直接填上，不再请求刮削源。扫描开始前会先读完新的段。
  已经完整扫描过、确实没有这个条目的行不保留。
- **语言不同的设备互不影响**。每行带着刮削时的语言，语言和本机这个媒体库不一致的行不应用；那台设备自己刮削、写自己的日志。
- **图片只同步地址**，图片文件仍由每台设备自己下载缓存。
- **合并重复条目不同步**，仍然是每台设备各自的。
- **另一台设备还没扫描到的新集**：新设备把一部剧的元数据从日志里填上之后，不会为了个别缺标题的集单独问刮削源，
  这些集要等先发现它们的设备刮削后才有标题。
- **`MKCOL` 被拒绝时文件放在同步文件旁边**（`/daview-sync.metadata-<设备>-<段号>.jsonl.gz`）。能不能建目录和能不能写一样靠试，
  这条退路只用本地模拟的 WebDAV 测过，还没有对 123 网盘实测。
- 同一份数据目录被复制到两台机器时，两边会写同一份日志。发现后后写的一方换一个新日志，把自己的行重新发一遍。
- 改同步文件路径之后，日志留在旧位置，本机发布过的行会在新位置重新发一遍。

## 持续集成

`.github/workflows/build.yml`：推送到 master / main、打 `v*` 标签、开 PR 或手动触发时运行。

| Job | 平台 | 做什么 |
| --- | --- | --- |
| `test` | ubuntu | `:core:jvmTest`；同时解析版本标签与安装包版本，供后面的 job 使用 |
| `build-android` | ubuntu | 编译 FFmpeg 解码库（有缓存），`assembleRelease` 出未签名 APK，再检查 APK 里的解码库 |
| `sign-android` | ubuntu | 用 SDK 自带的 `apksigner` 签名；只在 master / main / 标签的推送上运行 |
| `build-desktop-windows` | windows | `:composeApp:desktopTest`，拉 libmpv，`packageReleaseMsi` |
| `build-desktop-linux`、`build-desktop-macos` | ubuntu、macos | `packageReleaseDeb`、`packageReleaseDmg`；`.deb` 随后经 `scripts/repack-deb.sh` 放宽依赖并改用 xz 压缩（见下） |
| `publish-ci` | ubuntu | master 推送：把四个包和 `update.json` 放到 `ci` 预发布上，清单推到 `updates` 分支 |
| `release` | ubuntu | `v*` 标签：建 GitHub Release，同样发布清单 |
| `notify-telegram` | ubuntu | 把签名 APK 和各平台的成败发到 Telegram；没配 secret 就跳过 |

几个不显然的地方：

- **MSI 需要 WiX Toolset 3**。jpackage 用它生成 MSI，且不接受 WiX 4/5；runner 镜像里有 3.x 就直接用，
  没有才用 choco 装。
- **Windows job 校验固定版本 libmpv**（`scripts/libmpv-windows.json`），同时核对下载归档与 DLL 的 SHA-256。
  归档取自本仓库的 `libmpv-<日期>` Release，不依赖上游保留。
  下载失败、缓存损坏或校验失败都会阻止打包；不会发布缺少内置播放器的 MSI。
  `:composeApp:desktopTest` 也挂在这个 job 上，因为它是唯一已经在配置并构建 composeApp 的 runner。
- **APK release 启用 R8 压缩、混淆和资源裁剪，桌面 release 包启用 ProGuard**。反射、JNI、服务加载器的
  保留规则在 `composeApp/proguard-android.pro` 和 `composeApp/proguard-desktop.pro`。
  桌面 release 只开压缩和混淆，**不开优化**：ProGuard 的优化器会把较大的 Composable 方法改成它自己算错
  StackMapTable 的字节码，JVM 一链接这个类就抛 `VerifyError`。1.0.x 的 Windows 包就是这样——material3 的
  `ListItemKt` 一被画到就崩，凡是带 ListItem 的设置页都打不开；逐个关掉内联、局部变量重排和各类代码优化
  只是把错误挪到别处（见 [issue #302](https://github.com/Guardsquare/proguard/issues/302)、
  [issue #443](https://github.com/Guardsquare/proguard/issues/443)，到 7.9.1 仍未修）。
  桌面打包前 `:composeApp:verifyReleaseBytecode` 只用混淆后的 jar 运行：按类强制 JVM 校验**全部类**
  （应用类与依赖库类都算），对每个枚举走一遍 `Enum.valueOf`（混淆曾把 `values()` 改名，媒体库全被读成
  OTHER），再经发布包里的驱动打开 SQLite 并实际读取 Okio 缓冲流。依赖库类因可选依赖缺失而无法链接时
  只计数、不判失败；`VerifyError` / `ClassFormatError` 一律判失败，来自哪个 jar 都一样。
  每个平台的映射单独压缩归档，附源提交、版本及构建产物 SHA-256；Android 哈希对应签名前的 APK。
  CI artifact 保留 90 天；`ci` 预发布保留最近 40 个提交的映射 ZIP，正式标签 Release 也附带映射。
  桌面日志每次启动先记一行版本号，诊断时按它取同次构建的映射。
  签名在单独的 job 里做。
  签名用的四个 secret（`SIGNING_KEY_BASE64`、`ALIAS`、`KEY_STORE_PASSWORD`、`KEY_PASSWORD`）只在
  `sign-android` 里出现，密码经环境变量交给 `apksigner`；fork 来的 PR 拿不到它们，只会得到未签名的 APK。
- **`.deb` 的依赖要放宽才能装到旧发行版上**。jpackage 按构建机（Ubuntu 24.04）上的包名写依赖，其中 `libasound2t64`、
  `libpng16-16t64` 是 64 位 time_t 迁移后的新名字，Debian 12 和 Ubuntu 22.04 上不存在，包因此装不上。
  `scripts/repack-deb.sh` 把每个 `…t64` 依赖改成「`新名 | 旧名`」，并把成员改为 xz 压缩（Debian 11 的 dpkg 读不了 zstd）。
  jpackage 的安装/卸载脚本在 `set -e` 下注册桌面菜单，没有菜单目录的系统（无桌面环境、WSL、容器）上会让安装停在半配置、
  卸载也卸不掉，这两处改成失败只警告。文件内容与权限不变。脚本在模板里找不到恰好各一处菜单调用时会报错退出，
  所以升级 JDK 或 Compose 后 jpackage 模板若有变化，Linux 打包（以及依赖它的发布）会停下，需要先更新脚本。
- **第三方 action 钉在提交哈希上**，workflow 的默认权限是只读，只有两个发布 job 自己申请写权限。
- **Android 的 DTS / TrueHD 解码库在 CI 里现编**（`scripts/build-ffmpeg-decoder.sh`，LGPL，四个 ABI），
  见 `ffmpeg-decoder/README.md`。

## 桌面端的应用内播放

桌面端在应用窗口里直接放片，引擎是 **libmpv**。选它不是因为省事，是因为要的两个
NVIDIA 功能只有这条路走得通。

### 为什么画面是 mpv 自己的原生子窗口

- **RTX Video Super Resolution** 和 **RTX Video HDR** 都活在 D3D11 的视频处理器里
  （`ID3D11VideoContext::VideoProcessorSetStreamExtension` 加两个未公开的 NVIDIA GUID，
  Chromium / Firefox / mpv / VLC 四家实现逐字节一致），终点是一条 D3D11 swapchain。
- HDR 尤其如此：它必须被**呈现**在 PQ / BT.2020 色彩空间里。把帧经由 mpv 的 render API
  交给 Skia 合成，等于拿到像素、丢掉 swapchain，HDR 和 RTX 一起没。

所以 DAView 把一个重量级 AWT `Canvas` 的原生句柄交给 mpv 的 `wid`，mpv 在它下面建
自己的子窗口。直接后果是：**Compose 画的东西盖不到视频上**（`SwingPanel` 永远在
Compose 之上，实验开关 `compose.interop.blending` 在 DirectX 上是「擦掉前一个」）。

> `osc` / `input-default-bindings` / `input-vo-keyboard` 在 libmpv 的内置 profile 里
> 默认是关的（`mpv --show-profile=libmpv` 可以看到），但那只是默认值——脚本本身
> 编在 `libmpv-2.dll` 里，打开就能用。

### 控件画在哪：盖在画面上的一个独立透明窗口

「盖不到视频上」只对**同一个窗口**成立。所以控件条放进另一个窗口：无边框、背景透明、
永远不拿焦点的 `ComposeDialog`，归主窗口所有，贴在视频区域的底部，跟着主窗口移动、缩放、
进出全屏。两个顶层窗口由系统合成器叠在一起，控件出现和收起时**画面尺寸不变**。
早先控件条占着布局，它一出一进，画面就缩放一次；音轨和字幕也只能一条条循环。

| 东西 | 画在哪 | 怎么触发 |
| --- | --- | --- |
| 上一集 / 播放暂停 / 下一集、进度条、音量、倍速、章节、音轨、字幕、字幕大小与延迟、加载字幕文件、全屏、结束播放 | 浮在画面底部的控件窗口 | 鼠标一动就出来，停 3 秒收起；暂停、打开了列表、鼠标停在控件上时不收 |
| 调音量 / 倍速 / 字幕延迟时的即时读数，控件收起时的缓冲进度 | mpv 的 OSD（`show-text`） | 自动 |
| `#` / `j` 循环切轨时的整张轨道列表 | mpv 的 OSD | `#` / `j` |
| RTX 超分 / HDR 结果 | 起播 2.5 秒后在 OSD 报一次 | 自动 |
| 跳过片头 | 画面右下角另一个小浮窗 | 当前章节是片头、且控件收起时出现；Enter 也行 |

进度条上标出章节位置，悬停显示那一点的时间，点右侧时间在「总长 / 剩余」之间切换。
音轨和字幕是能点选的列表，当前项带勾；`#` / `j` 仍然是「切到下一条」，给习惯 mpv 的人。

平台做不到逐像素透明时，控件条落在自己那条深色底上——仍然盖在画面上，不挤画面。

**mpv 自带的 OSC 在这里用不了，所以根本不开。** 实测：嵌在别人窗口里的 mpv
收不到任何鼠标事件——整部片里 `mouse-pos` 一直是 `{x:0,y:0,hover:false}`，连
`input-cursor=yes` 也改不了。于是 OSC 的默认 `auto` 永远等不到那一下鼠标移动；
强行 `osc-visibility always` 把它叫出来，按钮也一样不响应点击。所以传输控件只能
DAView 自己画。

鼠标因此只有一个地方能抓到：重量级 AWT `Canvas` 上的监听器。控件条靠它唤回来；
画面上单击暂停（等过双击间隔才生效，否则双击会先暂停再恢复）、双击切全屏、滚轮调音量。
全屏且控件收起时，鼠标指针也一起隐藏。

> 坐标要取 `xOnScreen` 而不是组件坐标，否则有一个自己转起来的环：画面一变，
> AWT 把「组件在鼠标下面动了」报成鼠标移动，控件条又回来了。

**键两边都接。** 键盘焦点可能在 DAView 的窗口，也可能在 mpv 的子窗口，所以同一组键两边都绑：
Compose 这边直接处理；mpv 那边要么用 `keybind` 指回 DAView（`script-message` → 客户端消息），
要么直接绑成 mpv 命令（方向键），其余的是 mpv 自己的默认键。

| 键 | 作用 |
| --- | --- |
| 空格 | 播放 / 暂停 |
| ← / → | 后退 / 前进 5 秒 |
| ↑ / ↓ | 音量 ±5 |
| M | 静音 |
| PgUp / PgDn | 上一章 / 下一章 |
| F / F11 | 全屏 / 退出全屏 |
| `#` / J | 下一条音轨 / 下一条字幕 |
| `[` / `]` | 减速 / 加速 |
| `<` / `>` | 上一集 / 下一集 |
| Enter | 跳过片头 |
| Esc | 先关掉打开的列表，再退出全屏；**不会**结束播放 |
| Q | 结束播放 |

反过来也读：每 5 秒把 mpv 的 `aid` / `sid` 读回来映射成 DAView 的索引。mpv 自己也会
选轨道，默认键也还在，不读回来的话在 mpv 里换的轨道根本不会被记录，
换台设备续播时就落在没人选过的那条上。

### 这两个功能不叫 DLSS

DLSS 需要渲染管线提供运动矢量和深度，解码出来的视频帧没有这些。NVIDIA 自己也明确说
RTX Video Super Resolution **不使用** DLSS。面向视频的产品名就是
RTX Video Super Resolution 和 RTX Video HDR。

### 实测有效的配置

```
--vo=gpu-next --gpu-api=d3d11 --hwdec=d3d11va
--vf=d3d11vpp=scale=2:scaling-mode=nvidia:nvidia-true-hdr=yes
--target-colorspace-hint=yes
--d3d11-adapter=NVIDIA
```

四条踩过的坑，都写进了代码：

- **`scaling-mode=nvidia` 单独给没有任何效果。** 倍率为 1 且没有格式变化时，滤镜判定
  「不需要过滤」，视频处理器根本不会被创建，驱动扩展也就从没被设置过——没有报错，
  画面也没有区别。所以超分一定带 `scale > 1`（`VideoEnhancement` 里强制夹紧）。
- **`nvidia-true-hdr=yes` 会自己强制处理器存在**，所以只开 HDR 时不需要放大，也不该放大。
- **双显卡笔记本必须指定 `--d3d11-adapter=NVIDIA`。** 实测这台机器（RTX 4060 Laptop +
  Radeon 780M）不指定时 mpv 落在 780M 上，NVIDIA 扩展只会失败。设置页里可以自己选显卡
  （「自动」在开着 RTX 时就等于要求 NVIDIA）；列表是**问出来的**——`--d3d11-adapter=help`
  的输出拿不到，但设置这个选项时 mpv 会当场校验名字，所以只列出这台机器真的接受的。
  匹配是描述的前缀、不区分大小写，取第一个命中的。
- **要用 mpv 的 git master 构建，不能用编号版本。** RTX Video HDR 的两个关键提交
  （输出格式改 `X2BGR10`、按 HDR10 重新打标）在 0.41.0 之后才进 master，任何编号版本上
  这个开关都只是设了扩展、什么也不做。shinchiro 的 Windows 构建跟 master，可以直接用。

成功与否只能读 mpv 自己的日志（`d3d11vpp` 没有可查询的属性，超分那一路连能力探测都没有，
只看 `HRESULT`）。播放页上那两个状态标签就是这么来的：

```
NVIDIA RTX Super Resolution enabled.
NVIDIA RTX Video HDR enabled.
```

排障时加 `-Ddaview.mpv.log=1`，mpv 的日志会原样打到 stderr。

### libmpv 从哪来

Windows 包内置 `libmpv-2.dll`（约 115 MB），但它不在 git 里：

```powershell
./scripts/fetch-libmpv.ps1        # 下载并校验固定版本，放进 composeApp/nativeResources/windows/
```

CI 在打 MSI 前运行这一步，失败即停止打包。固定版本和两层 SHA-256 在 `scripts/libmpv-windows.json`；
归档缓存于 `build/native-cache/`，也可用 `-ArchivePath` 提供同哈希的离线归档。`libmpv-build.json`
随 DLL 打包，记录 mpv 和构建脚本的提交。升级固定版本后须重新做播放与全屏失焦验收。
上游只保留最近 30 个每日 release，Actions 缓存闲置 7 天也会被清掉，所以归档放在本仓库的
`libmpv-<日期>` Release 里，升级时把验收过的版本传上去再改 pin。当前这份只含 `libmpv-2.dll`：
上游的原归档已被清理，它由哈希一致的 DLL 重新打包而成，所以 `archiveSha256` 是这份的，
`dllSha256` 仍是上游构建的，原归档的哈希留在 `upstreamArchiveSha256`。脚本不会自动改用另一个版本。
mpv 的许可文本在 `app/resources/licenses/mpv/`；完整依赖的对应源码材料仍需发布验收，
版本与哈希记录不能替代这项工作。
运行时的查找顺序是：设置里手动指定的路径 → 安装目录的 `app/resources` →
源码树的 `composeApp/nativeResources/<os>/` → 系统安装位置 → 系统库搜索路径。
Linux / macOS 不内置，用系统装的 libmpv（`libmpv.so.2` / `libmpv.2.dylib`）；
这两个平台上 RTX 那两项不存在，其余功能一样。

**一个 DAView 管不到的前提**：这两项还要求用户在 NVIDIA 控制面板 / NVIDIA App 的
「调整视频图像设置」里把对应开关打开。没打开时驱动会照常接受调用并返回成功，
只是什么都不做——所以设置页把它们写成「请求」，播放页只报告 mpv 说了什么。

**许可**：shinchiro 的构建是 GPL（其 FFmpeg 用 `--enable-gpl --enable-version3` 编译，
实际是 GPLv3），内置它意味着分发时要承担相应义务。`d3d11vpp` 滤镜本身是 LGPLv2.1+，
需要 LGPL 的话得自己用 `-Dgpl=false` 配 LGPL 的 FFmpeg 重新构建 libmpv。

## 外置播放器的进度同步是怎么做的

PotPlayer 不会向任何人汇报播放位置——实测过：

- `%APPDATA%\PotPlayerMini64\Playlist\PotPlayerMini64.dpl` 里确实有 `playname=` 与 `playtime=`，
  但**用 URL 播放时不写 `playtime`**；自建带 `saveplaypos=1` 的播放列表也不会被回写。
- 注册表 `HKCU\Software\DAUM\PotPlayerMini64` 下只有加密的 `MInfo1/MInfo2`，不可用。

所以 DAView 不去猜 PotPlayer 的内部状态，而是**让播放地址指回自己**——这也是整个应用
里唯一还需要监听端口的地方，于是那个端口被压缩成了它该有的样子：

1. 客户端调 `MediaFacade.startPlayback`，`PlaybackPipe` 在 `127.0.0.1` 上临时开一个
   端口（端口号由系统分配），返回 `http://127.0.0.1:<port>/p/<会话 id>/<条目 id>/<文件名>`
2. 播放器向这个地址请求字节。于是每一次 `Range` 都看得见：
   - 有 Matroska `Cues` 时，字节偏移可以精确换算成时间戳
   - 没有索引时按「字节比例 × 时长」线性估算
3. 两次请求之间，位置按墙上时钟推进（正常 1 倍速播放时是准的）
4. 播放器停止读取超过 5 分钟，会话结束并落库；最后一个会话结束时，管道自己关掉

它不是一个服务端：只认路径里的会话 id，没有鉴权、没有 CORS、没有 JSON、不绑局域网，
播完就没有任何东西在监听。

界面会明确标注进度来源（`播放器上报` / `索引推算` / `时钟推算`），不会假装它是精确值。

PotPlayer 的续播用命令行 `/seek=hh:mm:ss`（实测有效），VLC 用 `--start-time`，mpv 用 `--start`。

### 这条链路的实测结果

用 `/Ani/Bocchi the Rock! (2022)/Season 01/Bocchi the Rock! - S01E01.mkv`（1.0 GB / 23:41）跑通：

```
启动 PotPlayer，命令行带 /seek=00:05:00
  t= 24s  pos=  294113 ms (04:54)  src=cue+clock     ← 由 Matroska Cues 定位，误差 6 秒
  t= 60s  pos=  330121 ms (05:30)  src=cue+clock
  t=132s  pos=  402135 ms (06:42)  src=cue+clock
关闭播放器后落库：positionMs=418245, played=false, audioStreamIndex=2, subtitleStreamIndex=1000
再次播放该集：startPositionMs=418245（客户端据此给 PotPlayer 传 /seek）
```

一个必须避开的坑：PotPlayer 打开 MKV 时会先读文件末尾的 `Cues`（实测偏移在 99.998% 处）。
如果把这次 `Range` 当成播放位置，会立刻把整集标记成"已看完"。因此末尾 8 MB 内的
读取被判定为索引读取而忽略，且任何 `Range` 都要静置 3 秒无新请求才会被采纳为播放位置
（打开文件时会连续发好几次探测请求，只有最后一次是真正的起播点）。
这两条行为有单元测试覆盖：`core/src/jvmTest/.../PlaybackServiceTest.kt`，管道本身则由 `PlaybackPipeTest` 覆盖。

**已知不足**：外置播放器暂停时这边无从得知，时钟会继续走。
代理模式下会用"已下载字节对应的时间"作上限压制这个误差，但缓冲区通常领先一两分钟，
所以暂停很久后的进度会偏大。

## 快速开始

需要 JDK 17+（推荐 Android Studio 自带的 JBR 21）；Android 构建另需 SDK Platform 37
（Coil 3.6 的 AAR 要求 `compileSdk >= 37`）。

打桌面 release 包（`packageRelease*`、`createReleaseDistributable`）要用**带 `jmods` 的 JDK**，
比如 Temurin、Corretto 21。Android Studio 自带的 `jbr` 没有 `jmods`，ProGuard 会以为一个 JDK 类都
不存在，报几万条 `can't find referenced class java.lang.String` 并以
`Please correct the above warnings first.` 失败；这时把 `JAVA_HOME` 指到带 `jmods` 的 JDK 再跑即可。

```bash
./gradlew :composeApp:run                        # 桌面端
./gradlew :composeApp:assembleDebug              # Android APK
./gradlew :composeApp:packageReleaseMsi                 # 桌面安装包（Windows）
```

安装包里带的版本号不是文件名上那个人看的标签，而是 **`MAJOR.MINOR.PATCH`**，
默认 `1.0.<提交数>`，CI 传 `"-PdaviewPackageVersion=..."` 覆盖（PowerShell 下必须带引号，否则它会在第一个点上
把参数切开）（主次号取最新 tag，
修订号取总提交数）。**它必须逐次变大**：jpackage 每次都生成新的 ProductCode，
而 ProductVersion 与已装的一样时，Windows Installer 既不当升级也不当降级，直接报
1638「已经安装了该产品的另一个版本」，只能先手动卸载。之前它永远是 `1.0.0`，
所以每一次更新都是这个下场。

`upgradeUuid` 也写死在 `build.gradle.kts` 里。jpackage 本来就会按包名推出一个稳定的
（name-based UUID），写死的就是它对 `DAView` 推出的那个值——不是为了改变行为，
是为了以后改包名时不会惄无声息地把所有已装副本变成孤儿。

没有要先启动的服务端，也没有令牌要填：应用一开就是首页。WebDAV 地址与刮削 API Key
在「设置」里填，或者用环境变量预置——启动时读取，盖过 `config.json` 里的同名项，
并且会在下一次保存设置时一起写进 `config.json`：

```bash
DAVIEW_WEBDAV_URL=https://webdav.example.com/webdav
DAVIEW_WEBDAV_USER=...
DAVIEW_WEBDAV_PASS=...
DAVIEW_TMDB_KEY=...
DAVIEW_TVDB_KEY=...
DAVIEW_BANGUMI_TOKEN=...
DAVIEW_DATA=./run           # 数据目录（config.json + daview.db + 图片缓存 + logs/）
```

> 凭据只写在数据目录下的 `config.json`，该目录已在 `.gitignore` 中。
>
> `config.json` 解析不了时（写到一半断电、磁盘满），应用从默认设置启动，原文件改名保留为
> `config.json.unreadable-<时间>`，不会被下一次保存覆盖。
>
> 桌面端的日志在 `<数据目录>/logs/daview.log`：当前文件加三个 2 MB 的旧文件，没人捕获的异常也记在里面。
>
> 同一个数据目录同一时间只由一个桌面端打开：它对目录里的 `daview.lock` 加锁，第二个 DAView 提示一句就退出。
> 两个实例共用一个数据库、一份配置和一个下载队列，会各跑各的同步、往同一批 `.part` 文件里写。

## 目录结构

```
shared/      KMP：DTO（jvm / android）
core/        KMP（jvm / android）：WebDAV、扫描、命名解析、刮削、SQLite、容器探测、
             图片缓存、播放会话、跨端同步。没有 HTTP 服务端，UI 直接调它
composeApp/  Compose Multiplatform 客户端（androidMain / desktopMain）
             src/app 同时注册进两个 JVM target——:core 的源码也是这么编的，
             所以 UI 能直接看见它，不必为「只有一个实现的接口」再加一层
ffmpeg-decoder/  Android 的 FFmpeg 音频解码（media3 的 decoder_ffmpeg，LGPL）；`.so` 由脚本编出来，不在 git 里
scripts/     拉 libmpv、编 FFmpeg 解码库、生成更新清单
docs/        架构说明与实测记录

共享源码放在 `src/core`（客户端是 `src/app`），**不能**放 `src/main`——传统 Android DSL
下那也是 AGP 自己的 main 源集，重复注册会让 `compileDebugKotlinAndroid` 一直报
UP-TO-DATE，APK 里带的是旧代码。

`core` 的两个 target 编译同一份源码。唯一真正有平台差异的是 SQL 驱动
（桌面 JDBC / AndroidX 内置 SQLite，避免低版本系统不支持 UPSERT），它是注入进 `ServerContext` 的，所以既不需要 expect/actual，
也不需要中间 source set。
```

## 已知限制

- **离线下载只在单元测试里跑过**：`OfflineLibraryTest` 用内存里的字节源验过整条链路，真实网盘、Android
  的前台服务与 Wi-Fi 门控、桌面的目录选择与「在文件夹中显示」都只编译过，没在真机上跑。
  Android 上「等 Wi-Fi」靠 `ConnectivityManager` 的 `NOT_METERED` 能力判断，热点被系统标成计费时也会等。
- **改下载目录不搬已有文件**：每条记录记着自己的绝对路径，旧文件留在旧目录照常播放；想搬得删了重下。
- **外置播放器的进度是推算值**：正常播放时误差在秒级（有 Matroska 索引时），但看不到暂停，
  长时间暂停后的进度会偏大。够用来续播，不能当精确计时。
- **直接关窗口会丢最多 5 秒进度**：内置播放器每 5 秒上报一次位置，而窗口的关闭按钮走的是
  `exitApplication()` 后紧跟 `exitProcess(0)`（`Main.kt`），Compose 的 `onDispose` 来不及跑，
  最后一次位置写不进去，mpv 也是被进程终止而不是正常退出。用播放页上的「结束播放」或返回键
  没有这个问题。这个退出顺序是既有行为，改它要先确认没有非守护线程会把进程挂住。
- **桌面的控件浮窗只用测试信号源跑过**：在一台 Windows（RX 7900 XT）上用 mpv 的 `lavfi` 测试源确认了
  窗口和全屏下控件都浮在画面上、控件出没时画面尺寸不变、全屏进出正常；真实片源、HDR 与 RTX 路径下没跑过。
  平台不支持逐像素透明时，控件条会是一条深色底，但仍盖在画面上。
- **控件浮窗要避开 skiko 的一个行为**：skiko 给每个 Compose 窗口挂的 `FullscreenAdapter` 会在窗口显示时
  调 `setFullScreenWindow(null)`，把整块屏幕上的全屏窗口踢出全屏。浮窗创建时就把它摘掉
  （`keepOwnerFullscreen`）；以后再加别的 Compose 窗口也要这么做，否则一弹出来主窗口就退出全屏。
- **Android 播放器的新交互只过了编译**：手势、锁屏、字幕文件加载都没在真机上验证过。
- **Android 上离开外部播放器面板就结束播放**：MX Player / VLC 是另一个应用，DAView 得不到它退出的通知，
  会话留着就只能一直保活下去，所以离开面板时一并结束。桌面能看到进程退出，离开面板不影响播放。
- **Android 上字幕延迟只对 ASS / SSA 有效**：这类字幕——外挂的和 MKV 内封的——是 DAView 自己画的，
  可以错开时间；SRT、VTT、PGS 等其余字幕交给 Media3 渲染，它没有字幕延迟的接口。
- **章节只读 Matroska**：MP4 的章节没有解析；没有章节的文件不会出现章节列表和「跳过片头」。
- **`keybind` 与 `show-text` 都可能被 mpv 拒绝而毫无动静**：绑不上的键和没人按的键从外面看
  一模一样。所以每个键都试两种写法（`SHARP` / `#`、`ESC` / `ESCAPE`），失败的会在起播 2.5 秒后
  用一条 OSD 消息报出来。要是那条消息本身也没出现，说明 OSD 这一层是死的，
  加 `-Ddaview.mpv.log=1` 看 mpv 的原始日志。
- **RTX 那两项能不能生效，应用无从判断**：`d3d11vpp` 不暴露可查询的属性，超分那一路连能力探测
  都没有，只看 `HRESULT`；而且用户还得在 NVIDIA 控制面板里打开对应开关，没打开时驱动照样返回成功。
  所以界面只报告 mpv 说了什么，不承诺画面真的变了。
- **暂无 iOS target**：`shared` 的结构已经允许加 `iosArm64/iosSimulatorArm64`，但需要 macOS 才能构建。
- **AGP 9 兼容**：目前用 `android.builtInKotlin=false` + `android.newDsl=false` 保留经典 KMP 布局，
  后续应迁移到 `com.android.kotlin.multiplatform.library`。
- **Material 3 Expressive** 来自 `org.jetbrains.compose.material3:material3:1.12.0-alpha03`；
  Compose 插件默认锁定的 1.9.0 里这些 API 还是 `internal`。
- 扫描时的容器探测每个文件要几次 HTTP 往返，首次扫描大库会比较慢（并发 6，单库上限 400 个文件，
  其余在播放时按需解析）。
- **bangumi.tv 对英文片名的搜索很差**：自动刮削带 `filter.type=[2]` 只搜动画（去掉它，同名的
  游戏、书籍、真人剧会挤进来，匹配率从 86% 掉回 34%）；手动指定里的搜索不带这个过滤，
  什么类型都能搜到。但英文文件夹名在 bangumi 上经常搜不出对的条目——把片名改成中文或日文再搜，
  或者直接填 id。
- **刮削需要自备 API Key**：没有 TMDB / TheTVDB Key 时，电影与电视剧库只会用文件名建库、没有海报和简介；
  番剧库可以只靠 bangumi.tv。bangumi.tv 默认**不会**作为电影 / 电视剧的兜底源——
  它只收录动画，会把同名的真人剧匹配成动画。
- **Windows 安装包没有代码签名**：MSI、其中 jpackage 的自定义动作 DLL 和 `DAView.exe` 都未签名。强制执行代码完整性策略
  （如「智能应用控制」）的 Windows 会拦下安装（Windows Sandbox 中实测 1603，事件日志为代码完整性拦截）；从浏览器下载的安装包
  首次打开会出现 SmartScreen 的未知发布者提示，应用内更新不经过浏览器，不触发这一提示。需要代码签名证书才能解决。

## 测试

```bash
./gradlew :core:jvmTest :composeApp:desktopTest
```

桌面发布包另有 `./gradlew :composeApp:verifyReleaseBytecode`：在 ProGuard 处理后的
JAR 上按类强制 JVM 校验（应用类、依赖库类都校验），并实际读取 Okio 缓冲流。
`createReleaseDistributable` 和 `packageRelease*` 会自动先跑这项检查；普通单元测试使用
未处理的依赖，覆盖不到这类发布包错误。

`:core:jvmTest` 覆盖命名解析（季 / 集 / 双语字幕 / 噪音过滤）、外置播放器的进度推算
（末尾索引读取不得跳到片尾、静置后才锚定、下载进度作为上限）、刮削匹配的取舍、
手动指定（钉住之后不得再搜索、换条目要清掉上一个匹配的字段、id 填错不能动已有数据），
特典季的排序（`Season 00` 不得抢在第 1 季前面，但「没有季」不等于第 0 季），
轨道沿用（上一集选的轨道按语言、外挂 / 内封、标题对到这一集；「关闭字幕」也沿用），
手动编辑过的字段不被重新刮削覆盖，MKV 章节的读取（默认版本、跳过隐藏章节、按时间排序），
刮削数据的增量同步（对着回环地址上的模拟 WebDAV 数请求：一次变化一个段、没有新内容时只读同步文件、从别处收到的行不回传、
基线与段的取舍、手动指定和手写字段优先、MKCOL 被拒时的退路），
以及离线下载（字幕跟着视频落到同一目录、某个字幕下不下来不拖累视频、从 `.part` 的长度续传而不是重来、
等 Wi-Fi 时取消要连文件夹一起清掉、上次进程留下的队列接着做、只下了视频的旧记录补字幕不重下视频、
文件名对 Windows 不合法的字符被替换）。

`:composeApp:desktopTest` 覆盖内置播放器里两块纯逻辑：RTX 滤镜串的拼装
（倍率 1 会让超分静默失效，所以被夹在 2–4；只开 HDR 时不放大）与 mpv 日志行的判读，
以及 DAView 的流索引到 mpv 轨道号的映射（外挂字幕排在内封之后、没有季的视频轨不算进去）。

需要真机与真 GPU 的部分不在自动测试里：libmpv 的加载与 `--wid` 嵌入、RTX 是否真的启用、
HDR 输出的色彩空间。这些是在一台 RTX 4060 + Radeon 780M 的机器上手工验的，
记录在 `docs/ARCHITECTURE.md` 第 5 节。
