# InkCard 自建 App 设计方案与开发计划

> 状态：v0.2，已确认 §11 中的全部决定。界面按 §7 的信息架构实现。
> 协议细节见 `inkcard_ble_protocol.md`，六色编码参考实现见 `inkcard_sixcolor.py`。

## 0. 范围与前提

- 目标：targetSdk / compileSdk = 37（Android 17）。minSdk = 33（Android 13）。
- 卡片：Holyiot 系列 Xiao/New 协议，经 NUS 通信。v1 只实现六色（colorType=4）的 528×792、300×400 编码；其他颜色类型或分辨率在连接时识别出来，提示“暂不支持”，编码器接口预留扩展。
- 不做：账号体系、云同步、OTA、NFC 绑定、轮播模式、多卡同时上传。

## 1. 技术选型

| 领域 | 选型 | 说明 |
|---|---|---|
| 语言/构建 | Kotlin 2.x，Gradle Kotlin DSL + Version Catalog | |
| UI | Jetpack Compose + Material 3（含 M3 Expressive 组件）+ material3-adaptive | 动态取色（Material You），无动态取色时用品牌配色 |
| 导航 | Navigation 3 | 支持预测性返回动画，可与 adaptive 的 list-detail 场景配合 |
| 依赖注入 | Hilt | |
| 异步 | Kotlin Coroutines / Flow | |
| 持久化 | Room（历史、任务）、DataStore（设置） | |
| 网络 | OkHttp + okhttp-sse + kotlinx.serialization | 只调用少量接口，不引入 Retrofit。OpenAI 与 Anthropic 兼容接口都直接用 HTTP 调用，不用官方 SDK，因为自建服务和代理的地址、鉴权各不相同（§3.11） |
| 图片加载 | Coil 3 | 历史缩略图 |
| BLE | Nordic Android-BLE-Library（含 ble-ktx 协程扩展） | 负责 GATT 操作串行化、MTU 协商、写入流控 |
| 设备发现 | CompanionDeviceManager（CDM） | 系统设备选择器，不需要 BLUETOOTH_SCAN 和定位权限 |
| 测试 | JUnit5、Turbine、Compose UI Test | 协议模块用 Python 参考实现生成的测试向量对拍 |

minSdk 33 的好处：Android 13 起有 POST_NOTIFICATIONS、应用内语言 API（LocaleManager）和系统照片选择器，可以少写一批旧版本分支。需要按版本分支处理的地方：

| 能力 | 最低版本 | 低版本处理 |
|---|---|---|
| `Notification.ProgressStyle`、Live Update | 36 | `NotificationCompat` 回退为普通进度条 |
| `ACCESS_LOCAL_NETWORK` | 37 | 低版本无此权限，直接访问局域网 |
| CDM `AssociationInfo.associatedDevice` | 34 | 33 上从结果 Intent 的 `EXTRA_DEVICE`（ScanResult）取设备 |
| 前台服务类型专用权限 `FOREGROUND_SERVICE_*` | 34 | 33 上声明不生效也无害 |
| 预测性返回系统动画 | 34 | 33 上为普通返回，App 内动画不受影响 |

## 2. 架构

### 2.1 模块

```
:app                 Compose UI、ViewModel、导航、Service、Activity
:core:protocol       纯 Kotlin/JVM，无 Android 依赖：帧构造与解析、六色量化编码、分包、抖动算法
:core:ble            CardConnection（连接、MTU、notify、命令-应答、图像发送状态机）
:core:llm            ImageGenClient、ChatClient（OpenAI 兼容接口）、提示词模板渲染
:core:render         离屏 WebView 渲染、图像后处理管线（缩放、调色、抖动、预览）
:core:data           Room、DataStore、密钥加密、历史文件存储
```

`:core:protocol` 不依赖 Android，可在 JVM 上直接跑单元测试，并与 `inkcard_sixcolor.py` 的输出逐字节比对。

### 2.2 分层与数据流

```
UI (Compose) ──> ViewModel ──> UseCase ──> Repository / Client
                                  │
                                  └─> TaskService（前台服务，串行任务队列）
                                         ├─ GenerateStep   (LLM 文生图 / 文生 HTML)
                                         ├─ RenderStep     (WebView 渲染 / 后处理)
                                         ├─ EncodeStep     (量化 + 编码 + 分包)
                                         └─ UploadStep     (BLE 发送 + 等待 91 02 st)
```

所有耗时操作都以“任务”（Task）形式提交给 `TaskService`。任务状态写入 Room，UI 和通知都订阅同一个 `StateFlow<TaskState>`，进程被杀后重启时，未完成任务标记为“已中断”并允许重试。

### 2.3 统一图像管线

四种来源最终汇合到同一条管线：

```
来源图像 ──> 裁切(用户) ──> 缩放到 W×H ──> 后处理 ──> 六色量化(可选抖动) ──> 预览 ──> 编码分包 ──> 上传
 b1 选图      ✓              ✓              ✓
 b2 分享      ✓              ✓              ✓
 b3 文生图    可选           ✓              ✓
 b4 HTML      ✗(已是 W×H)    ✗              仅量化，不抖动
```

## 3. 功能设计

### 3.1 (a) 发现、连接与读取卡片信息

**首次添加（CDM 关联）**
1. 用户点“添加卡片”，App 调用 `CompanionDeviceManager.associate()`，过滤器为 `BluetoothLeDeviceFilter`，名称正则 `(?i).*(XIAO|INKCARD|HOLY|IOT).*`（与 MemoInk 的 `isDiscoverableDeviceName` / `isBadgeDeviceName` 一致）。
2. 系统弹出设备选择器，用户选中卡片，App 拿到 `AssociationInfo`，保存 MAC 与关联 ID。
3. 申请 `BLUETOOTH_CONNECT`（首次连接前才申请），然后连接并读取信息。

CDM 的好处：不需要 `BLUETOOTH_SCAN` 和定位权限；系统负责扫描界面；以后可以用 `startObservingDevicePresence` 做“卡片进入范围自动更新”的自动化。

**连接与查询（每次）**
```
connectGatt(autoConnect=false, TRANSPORT_LE)
 → requestMtu(517)（至少需要 4 + packetContentBytes + 3 字节）
 → requestConnectionPriority(HIGH)
 → discoverServices，定位 NUS 6E400001 / 写 6E400002 / 通知 6E400003
 → 打开 6E400003 的 CCCD
 → AC FF CA                     设备信息
 → AC 20 CA 04 00 00 00 00      能力+电量：screenType、colorType、W、H、packetContentBytes、battery、busy
```
- 写入类型：特征支持 writeNoResponse 时优先使用（与 MemoInk 一致），否则用 write。每次写入等 `onCharacteristicWrite` 回调后再发下一包，由 BLE 库负责排队。
- 查询结果缓存到 Room 的 `Card` 表（型号、分辨率、colorType、电量、更新时间）。卡片休眠断开后，界面显示缓存信息和“上次更新于…”。
- `AC 21 CA` 的确切含义（清屏或准备）尚未验证，验证前**不在查询流程中发送**。
- **多卡片**：可以关联并保存多张卡片，但同一时间只连接和操作一张“当前卡片”。`CardConnection` 是单例；切换当前卡片时先断开旧连接。任务排队时记录目标卡片 ID，执行时如果目标不是已连接的卡片，就先断开再连接目标卡片。

**卡片信息展示**：名称、MAC、分辨率、颜色类型（2/3/4/6/7 色）、电量（含低电量警告）、是否支持（编码器能否处理该分辨率和颜色类型）。

### 3.2 (b1) 系统图片选择器

1. `ActivityResultContracts.PickVisualMedia(ImageOnly)`，不需要任何存储权限。
2. 用 `ImageDecoder` 按目标尺寸降采样解码（长边不超过 2048），读取 EXIF 方向，避免大图占用内存（Android 17 新增了按设备 RAM 的应用内存上限）。
3. 进入编辑页（§3.7）。

### 3.3 (b2) 接收系统分享

- 单独的 `ShareActivity` 声明 `ACTION_SEND` + `image/*` 的 intent-filter，`taskAffinity=""`、`excludeFromRecents=true`。这样分享流程在独立任务中运行，返回手势直接回到来源应用，预测性返回动画也会显示“回到来源应用”。
- 收到 URI 后**立即**把图片复制到 `cacheDir/incoming/`。分享方授予的 URI 读权限是临时的，Activity 结束后可能失效。
- 随后连接当前卡片读取分辨率。如果本地有缓存的卡片信息，先用缓存的宽高比显示裁切界面，连接成功后再校验；分辨率变了就提示重新裁切。
- 没有已关联卡片时，引导用户先添加卡片。

### 3.4 (b3) 文生图

1. 用户输入提示词，可选模板。模板变量见 §3.8。
2. 调用用户配置的文生图端点，目前只有 OpenAI 兼容的 `…/images/generations`（§3.11），`response_format=b64_json`。尺寸选服务商支持的、与卡片宽高比最接近的规格（例如 3:4 的卡片请求 1024×1536 或 768×1024）。Anthropic Messages API 没有图像生成能力，所以 b3 不支持 Anthropic 兼容端点。
3. 默认模板要求模型：平涂色块、高对比、只用黑白红黄蓝绿、无渐变、粗轮廓、无细小文字。这能显著减少量化后的噪点。
4. 生成完成后默认进入预览确认（§3.12），然后进入编辑页，默认自动居中裁切，用户可调整。后处理默认开启 Floyd–Steinberg 抖动。设置中开启“自动上传”时，跳过预览和编辑，自动居中裁切后直接上传。
5. 生成过程无法获得真实进度，通知显示不定进度条和已耗时。

### 3.5 (b4) 文生 HTML + 离屏 WebView 渲染

1. 用户输入内容（日程、行程等），调用用户配置的对话端点，可以是 OpenAI 兼容或 Anthropic 兼容（§3.11），使用流式输出（SSE），通知里显示已接收字数。
2. 从回复中提取 HTML：优先取 ```` ```html ```` 代码块，否则取 `<html>…</html>`。
3. 套用外壳：注入固定的 CSS 重置（`html,body{margin:0;width:Wpx;height:Hpx;overflow:hidden}`）和 `<html lang="…">`。`lang` 决定中日文字形（简中、繁中、日文的同一汉字字形不同）。
4. 离屏渲染（§3.6），保证 1 CSS px = 1 卡片像素。
5. 溢出检测：读取 `WebView.contentHeight`（不需要 JS），超过 H 时自动带着“内容超出 N px，请精简”重试一次，仍超出则提示用户。
6. 后处理只做最近色量化，不抖动，保证文字边缘干净。
7. 历史中保存 HTML 源码，可以修改后重新渲染，不必再次调用 LLM。
8. 渲染完成后默认进入预览确认（§3.12）；开启“自动上传”时直接上传。

### 3.6 离屏 WebView 渲染器

```kotlin
// Application.onCreate 中，创建任何 WebView 之前
WebView.enableSlowWholeDocumentDraw()
```
- 在主线程创建 WebView，`setLayerType(LAYER_TYPE_SOFTWARE)`，`measure/layout` 为 W×H 物理像素；viewport 设为 `width=W`，配合 `useWideViewPort`/`loadWithOverviewMode`，使页面缩放为 1:1。
- 加载用 `loadDataWithBaseURL("https://appassets.androidplatform.net/", html, …)`，字体等资源通过 `WebViewAssetLoader` 从 assets 提供。
- 在 `postVisualStateCallback` 回调中 `draw(Canvas(bitmap))`。`onPageFinished` 时页面可能还没绘制完，此时截图常得到白图。
- 安全设置：`javaScriptEnabled=false`、`allowFileAccess=false`、`allowContentAccess=false`、`blockNetworkLoads=true`；`shouldInterceptRequest` 对 appassets 以外的所有请求返回空响应。LLM 生成的 HTML 一律视为不可信内容。
- 渲染超时 10 s。WebView 实例用完即 `destroy()`。
- **待验证风险**：App 在后台、WebView 未挂到任何窗口时能否正常绘制。见 §10 风险 R2 和 M0 技术验证。

### 3.7 编辑页（裁切、缩放、后处理）

- **裁切**：自写 Compose 裁切组件。裁切框固定为卡片宽高比，图片支持双指缩放、平移、90° 旋转。用 `Matrix` 计算源图裁切区域，再用高质量滤波缩放到 W×H。
- **后处理参数**：亮度、对比度、饱和度、锐化；抖动算法（无 / Floyd–Steinberg / Atkinson）。
- **预览**：实时显示六色量化后的效果，可切换“原图 / 卡片效果”。预览在后台协程计算，参数变化时取消上一次计算（`collectLatest`）。
- **调色板**：编码时始终映射到设备颜色码；量化时可选用“实测调色板”（墨水屏实际显示的红、黄比 sRGB 纯色暗）。v1 先用纯色调色板，实测调色板放到后续版本。
- 编辑参数保存到历史记录，可以从原图重新编辑。
- 有未保存的修改时，返回手势弹出确认（`PredictiveBackHandler` 中处理）。

### 3.8 提示词模板

- b3、b4 各自维护模板列表，至少一个默认模板，可新增、编辑、删除、恢复默认。
- 模板变量（`{{name}}` 语法，渲染时转义）：

| 变量 | 含义 |
|---|---|
| `{{input}}` | 用户输入 |
| `{{width}}` / `{{height}}` | 卡片分辨率 |
| `{{palette}}` | 可用颜色，如 `#000000,#FFFFFF,#FF0000,#FFFF00,#0000FF,#00FF00` |
| `{{lang}}` | 当前界面语言，如 `zh-Hans` |
| `{{now}}` | 当前日期时间与时区 |

- b4 默认模板约束：输出单个完整 HTML 文件；只用内联 CSS；不用 JS、外部资源、图片、渐变、阴影；只用 `{{palette}}` 中的颜色；正文字号不小于 18px；内容必须在 `{{width}}×{{height}}` 内放下。
- 默认模板随界面语言提供四种语言版本。

### 3.9 (c) 历史缓存

**Room 表 `history`**：`id`、`source`（PICK/SHARE/T2I/HTML）、`createdAt`、`cardW`/`cardH`/`colorType`、`prompt`、`templateId`、`editParams`（JSON）、`uploadState`、`lastUploadedAt`、`lastCardId`、`pinned`。

**文件**：`filesDir/history/<id>/`
- `original.webp`：原图，长边不超过 2048
- `processed.png`：W×H 六色结果，用于缩略图和重新上传
- `source.html`：b4 的 HTML 源码

编码后的字节不保存，重新上传时从 `processed.png` 即时编码。

**功能**：网格浏览、按来源筛选、详情、重新上传、重新编辑、重新渲染（b4）、置顶、删除、导出分享。导出时通过 FileProvider 分享，并**显式添加** `FLAG_GRANT_READ_URI_PERMISSION`（Android 18 起系统不再为 `ACTION_SEND` 自动授权）。

**清理策略**：设置中可选上限（默认 200 条或 500 MB），超出后按时间删除最旧的未置顶记录。

### 3.10 (d) 设置

| 分组 | 项目 |
|---|---|
| 文生图（b3） | 端点 URL（只接受 `…/images/generations`）、API Key（可留空）、模型名、图像尺寸、超时、“测试连接” |
| 文生 HTML（b4） | 端点 URL（`…/chat/completions` 或 `…/messages`，自动识别协议）、API Key（可留空）、模型名、温度、最大输出 token 数、超时、“测试连接” |
| 高级 | 鉴权头：自动 / 强制 `Authorization: Bearer`（部分 Anthropic 兼容代理只认 Bearer） |
| 提示词模板 | b3 / b4 模板管理 |
| 上传 | 生成完成后自动上传（默认关闭，即先预览确认）；默认抖动算法 |
| 存储 | 历史上限、清空历史 |
| 通用 | 应用语言（跳转系统的应用语言设置）、主题（跟随系统/浅色/深色）、动态取色开关 |
| 关于 | 版本、开源许可 |

API Key 的存储与传输要求见 §8。

### 3.11 LLM 接口适配（按 URL 后缀自动切换）

用户填写**完整端点 URL**。App 只看 URL 的路径部分（忽略查询参数和末尾的 `/`），按后缀选择协议：

| 路径后缀 | 协议 | 用于 |
|---|---|---|
| `/chat/completions` | OpenAI Chat Completions | b4 |
| `/messages` | Anthropic Messages | b4 |
| `/images/generations` | OpenAI Images | b3 |

- 后缀无法识别时，保存按钮不可用，提示可接受的后缀。如果用户只填了基础地址（如 `https://host/v1`），在输入框下方给出补全建议：“…/v1/chat/completions”“…/v1/messages”。
- 只看后缀，所以 Azure OpenAI 这类带部署名和 `?api-version=` 的地址、Ollama 等自建服务的 OpenAI 兼容地址，都能识别。
- 设置页在 URL 下方实时显示识别结果，例如“已识别：Anthropic Messages”。

**两种对话协议的差异**（由 `ChatClient` 的两个实现分别处理，上层只拿到统一的文本流）：

| 项目 | OpenAI Chat Completions | Anthropic Messages |
|---|---|---|
| 鉴权 | `Authorization: Bearer <key>` | `x-api-key: <key>` + `anthropic-version: 2023-06-01` |
| Key 为空 | 不发鉴权头（自建服务常不需要） | 同左 |
| 系统提示词 | `messages[0]`，`role=system` | 顶层 `system` 字段 |
| 最大输出 | `max_tokens` 可选 | `max_tokens` **必填**，默认 8192 |
| 温度 | 0–2 | 0–1，超出时截断 |
| 流式开关 | `stream: true` | `stream: true` |
| 取增量文本 | `data:` 行的 `choices[0].delta.content`，`data: [DONE]` 结束 | `content_block_delta` 事件中 `delta.type == "text_delta"` 的 `delta.text`；`message_stop` 结束；忽略 `ping`、`thinking_delta` 等其他事件 |
| 输出被截断 | `finish_reason == "length"` | `message_delta` 中 `stop_reason == "max_tokens"` |
| 错误格式 | `{"error":{"message","type","code"}}` | `{"type":"error","error":{"type","message"}}`；流中也可能出现 `error` 事件 |
| 可重试错误 | 429、5xx | 429、500、529（过载） |

- 请求只用两种协议都有的最小字段集（模型、系统提示词、单条用户消息、最大输出、温度、流式），不启用思考、工具调用、结构化输出等扩展功能，以提高与自建服务的兼容性。
- 输出被截断时，HTML 多半不完整：提示用户增大“最大输出 token 数”，不进入渲染。
- 重试：429 和 5xx 按指数退避最多重试 2 次，优先遵守 `retry-after` 响应头；4xx 其他错误不重试，直接显示服务端返回的错误信息（不包含 Key）。
- 模型名由用户填写。Anthropic 官方端点的输入框提示示例为 `claude-opus-4-6`。
- **测试连接**：对话端点发送一条极短的请求（`max_tokens` 16），一次验证地址、Key 和模型名。文生图端点生成图片会产生费用，所以先尝试同级的 `GET …/models` 验证 Key；该接口不存在时只检查地址可达，并提示“Key 将在首次生成时验证”。

### 3.12 生成结果预览确认

- 默认（未开启自动上传）：b3/b4 任务执行到“生成完成”后停止，历史记录状态为“待确认”。`task_result` 渠道发通知“生成完成，点击预览”，带“查看”和“上传”两个操作。“上传”按默认参数直接上传。
- 预览页显示卡片效果图，提供：上传、编辑（进入 §3.7 编辑页）、重新生成、丢弃。b4 还可以查看和修改 HTML。
- 开启自动上传后，任务从生成一路执行到上传，结束时只发结果通知。

### 3.13 局域网自建 LLM

**判定“局域网地址”**：主机名解析后的地址属于以下范围之一。

| 范围 | 说明 |
|---|---|
| `127.0.0.0/8`、`::1` | 本机回环（如手机上 Termux 跑的 llama.cpp） |
| `10.0.0.0/8`、`172.16.0.0/12`、`192.168.0.0/16` | IPv4 私有地址 |
| `169.254.0.0/16`、`fe80::/10` | 链路本地 |
| `fc00::/7` | IPv6 唯一本地地址 |
| `100.64.0.0/10` | CGNAT 段，Tailscale 等组网工具使用 |

**权限**：Android 17 及以上，端点是局域网地址（回环除外，需实测）时，在保存设置时申请 `ACCESS_LOCAL_NETWORK`。用户拒绝则保存仍然成功，但显示“无法访问局域网”的提示和跳转系统设置的入口。执行任务前再检查一次，权限被撤销时任务直接失败并说明原因。

**明文 HTTP**：局域网服务多半只有 HTTP（如 Ollama 默认 `http://<ip>:11434`）。局域网地址无法在编译时列举，所以：
1. `network_security_config.xml` 的 `base-config` 设 `cleartextTrafficPermitted="true"`（不用已计划废弃的 `usesCleartextTraffic`）。
2. 在 App 层收紧：OkHttp **网络拦截器**在连接建立后、请求发出前读取实际连接的 IP（`chain.connection().route().socketAddress`）。`http://` 请求的目标不在上表范围内时，直接中止，不发送请求。这样 API Key 和用户输入不会以明文发往公网。
3. WebView 已禁止所有网络加载，不受这项配置影响。

**HTTPS 自签名证书**：v1 不支持。支持它需要让 App 信任用户安装的 CA，会影响所有连接。局域网内请用 HTTP（已限制在局域网），或使用公共 CA 签发的证书。

**超时**：本地模型生成慢。SSE 用“空闲超时”（默认 60 s 内没有任何数据才算超时），不设总超时；非流式请求的读超时默认 120 s，可在设置中调整。

**使用提示**（显示在设置页帮助中）：Ollama 需在服务端设置 `OLLAMA_HOST=0.0.0.0` 才会监听局域网；OpenAI 兼容端点为 `http://<ip>:11434/v1/chat/completions`。

## 4. 后台任务与实时通知

### 4.1 TaskService

- 一个前台服务，内部是串行任务队列。BLE 同一时间只连一张卡，串行执行最简单。
- manifest 声明 `foregroundServiceType="dataSync|connectedDevice"`，按当前步骤调用 `startForeground(id, notification, type)`：
  - LLM 生成阶段用 `dataSync`（Android 15 起每 24 小时累计上限 6 小时，对本场景足够）。
  - BLE 上传阶段用 `connectedDevice`（前提：已获得 `BLUETOOTH_CONNECT` 或存在 CDM 关联）。
- 只在 App 位于前台时由用户操作启动，不涉及后台启动前台服务的限制。以后做自动化（如 Tasker 广播触发）时，可利用 CDM 关联申请 `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`。
- 队列为空时 `stopSelf()`。

备选方案：LLM 阶段改用 JobScheduler 的用户发起数据传输任务（UIDT，`setUserInitiated(true)`）。它是 Google 推荐的长时网络传输方式，但需要两套机制，v1 不采用。

### 4.2 上传状态机（Xiao 协议）

```
[连接+查询] → 校验分辨率/colorType/电量/busy
 → 编码分包（packetContentBytes 取自 AC 20 应答，缺省 192）
 → 轮询 AC 2F CA（15 s 内，状态 0=就绪，1=忙则等待后重试）
 → 顺序写入全部 AC 02 包（进度 = 已写包数 / 总包数）
 → 等待 notify 91 02 <st>（Android 端超时 90 s；st=00 成功）
 → 失败（写入失败或确认超时）：断开重连，整图重发一次
```

- 不发送 `AC 03 CA`（只有三色设备需要）。
- 取消：停止写入并断开连接。卡片收到半帧数据后的行为需要实测（§10）。

### 4.3 通知

| 渠道 | 重要性 | 用途 |
|---|---|---|
| `task_progress` | LOW | 前台服务的进行中通知，实时进度 |
| `task_result` | DEFAULT | 完成或失败；点击打开对应历史详情 |

- 进行中通知使用 `Notification.ProgressStyle`（Android 16+），分段显示“生成 → 渲染 → 上传”，上传段为确定进度；并调用 `setRequestPromotedOngoing(true)` 申请 Live Update，状态栏显示进度胶囊（`setShortCriticalText`，如 “37%”）。低于 Android 16 时由 `NotificationCompat` 回退为普通进度条。
- 通知操作：“取消”；完成后“查看”“重新上传”。
- 刷新频率限制在每 500 ms 一次以内，避免被系统限流。

## 5. 权限

原则：manifest 只声明必要权限；运行时权限在首次用到对应功能时才申请，并先在界面里说明用途。

| 权限 | 类型 | 何时申请 | 用途 |
|---|---|---|---|
| `BLUETOOTH_CONNECT` | 运行时（附近设备） | 首次连接卡片前 | GATT 连接 |
| `POST_NOTIFICATIONS` | 运行时 | 首次提交后台任务时 | 进度与结果通知；拒绝后任务仍执行，只是在前台显示进度 |
| `ACCESS_LOCAL_NETWORK` | 运行时（附近设备组），仅 Android 17+ | 端点为局域网地址时，在保存设置时申请（§3.13） | Android 17 起访问局域网（如自建 Ollama）必须有此权限 |
| `INTERNET` | 普通 | 安装时 | 调用 LLM |
| `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC`、`FOREGROUND_SERVICE_CONNECTED_DEVICE` | 普通 | 安装时 | TaskService |
| `POST_PROMOTED_NOTIFICATIONS` | 普通 | 安装时 | Live Update 通知 |

**不申请**：`BLUETOOTH_SCAN`（CDM 代替扫描）、定位、`READ_MEDIA_IMAGES`（照片选择器和分享 URI 授权代替）、`SYSTEM_ALERT_WINDOW`、`WAKE_LOCK`（仅在实测发现息屏时传输停滞才加）。

`BLUETOOTH_CONNECT` 与 `ACCESS_LOCAL_NETWORK` 同属“附近设备”权限组，用户授予前者后，后者通常不会再弹窗。

## 6. 多语言

- 语言：英文（默认 `values/`）、简体中文 `values-b+zh+Hans/`、繁体中文 `values-b+zh+Hant/`、日文 `values-ja/`。用 BCP-47 脚本限定符，台湾、香港、澳门的繁体用户都能命中。
- AGP 开启 `androidResources.generateLocaleConfig = true`，配合 `res/resources.properties`（`unqualifiedResLocale=en`），系统设置里自动出现“应用语言”。App 内的语言选项直接跳转 `Settings.ACTION_APP_LOCALE_SETTINGS`。
- 文案一律用字符串资源与 `pluralStrings`，日期时间用 `DateTimeFormatter.ofLocalizedDateTime`。
- 默认提示词模板也要四种语言版本；HTML 外壳的 `lang` 跟随界面语言，确保汉字字形正确。
- 用 Android Lint 的 `MissingTranslation` 设为 error，CI 中检查漏译。

## 7. 界面与导航

### 7.1 信息架构

```
顶层（NavigationSuiteScaffold：手机底部导航栏，平板/折叠屏导航轨）
├─ 卡片      当前卡片状态卡（预览图、分辨率、颜色、电量、连接状态）
│            卡片切换 / 添加卡片
│            FAB 菜单：选择图片 | AI 生成图片 | AI 排版
├─ 历史      网格（ListDetailPaneScaffold：大屏左右分栏）
└─ 设置

二级页面
├─ 编辑页        裁切 → 调整 → 卡片效果预览 → 上传
├─ AI 生成页     提示词输入、模板选择、生成、结果预览 → 编辑页 / 直接上传
├─ AI 排版页     内容输入、模板选择、生成、渲染预览、查看/修改 HTML → 上传
├─ 历史详情
└─ 设置子页      API 配置、模板编辑
```

任务进行中，卡片页和相关页面顶部显示进度条与当前步骤，和通知内容一致。

### 7.2 Material 3 与系统 UI

- **边到边**：`enableEdgeToEdge()`，所有页面正确处理 `WindowInsets`（Android 16 起不能再关闭边到边）。
- **预测性返回**：targetSdk 36 起默认启用，`onBackPressed` 不再被调用。页面切换由 Navigation 3 提供返回预览动画；底部动作面板、搜索栏等 M3 组件自带预测性返回。编辑页有未保存修改时用 `PredictiveBackHandler` 拦截确认。分享流程在独立任务中，返回时显示“回到来源应用”的系统动画。
- **大屏**：Android 17 起，targetSdk 37 的应用在最小宽度 ≥600dp 的屏幕上无法锁定方向和宽高比，所有页面都要适配横屏和窗口缩放。编辑页在宽屏下采用左预览右参数的布局。
- **主题**：动态取色 + 浅色/深色；卡片效果预览区域固定使用真实六色，不受主题影响。

## 8. 安全

- **API Key**：用 Android Keystore 生成的 AES-GCM 密钥加密后存入 DataStore（`security-crypto` 的 EncryptedSharedPreferences 已废弃，不再使用）。`data_extraction_rules.xml` 把该文件排除在云备份和设备迁移之外。界面中默认遮掩显示。
- **日志**：OkHttp 日志拦截器只在 debug 构建开启，并用 `redactHeader("Authorization")`。错误信息中不回显 Key。
- **传输**：公网端点只允许 HTTPS；明文 HTTP 只允许发往局域网地址，由网络拦截器按实际连接 IP 强制执行（§3.13）。Android 17 对 targetSdk 37 默认启用证书透明度（CT）和 ECH，无需额外处理。
- **LLM 输出**：HTML 按不可信内容处理（§3.6）；从回复中提取图片和 HTML 时校验大小上限（例如图片 20 MB、HTML 512 KB）。
- **输入校验**：API 地址必须是合法的 http(s) URL；分享进来的文件校验 MIME 和解码结果，解码失败直接提示。
- **BLE**：只向已关联且通过 NUS 服务校验的设备写入。
- **组件导出**：只导出 `MainActivity` 和 `ShareActivity`；`TaskService` 不导出。

## 9. 开发计划

按里程碑推进，每个里程碑都有可在真机上验证的交付物。先做技术验证（M0），排除风险最大的未知项，再搭正式工程。

| 里程碑 | 内容 | 验收标准 |
|---|---|---|
| **M0 技术验证** | ① 最小 BLE Demo：连接真卡，`AC FF CA`、`AC 20 CA` 查询，发送 Python 生成的 `packets.hex`；② 后台离屏 WebView 渲染 W×H；③ ProgressStyle + Live Update 通知 | 卡片显示测试图并回 `91 02 00`；确认分辨率、packetContentBytes、写入类型、`AC 21 CA` 含义；App 退到后台时能渲染出正确的 W×H 位图 |
| **M1 工程骨架** | 多模块工程、主题、Navigation 3、四种语言资源框架、`:core:protocol` 的 Kotlin 移植 | 协议模块单测通过，与 Python 测试向量逐字节一致 |
| **M2 卡片连接（a）** | CDM 关联、`CardConnection`、卡片页、卡片信息缓存、`BLUETOOTH_CONNECT` 按需申请 | 添加、连接、刷新信息、断线重连可用 |
| **M3 选图上传（b1）** | 照片选择器、编辑页（裁切、后处理、预览）、`TaskService`、通知 | 选图到卡片显示完整跑通；切到后台继续上传；通知进度准确；取消可用 |
| **M4 分享（b2）** | `ShareActivity`、URI 复制、连接后校验比例 | 从相册、浏览器分享图片都能完成上传；返回手势回到来源应用 |
| **M5 历史（c）** | Room 历史表、文件存储、网格与详情、重新上传、清理策略 | 四种来源的记录都能保存和重新上传 |
| **M6 设置与 LLM 客户端（d）** | API 配置、URL 后缀识别、OpenAI/Anthropic 两种 `ChatClient`、Key 加密存储、测试连接、模板管理、局域网判定与明文拦截、`ACCESS_LOCAL_NETWORK` 按需申请 | OpenAI 兼容、Anthropic 兼容、局域网 Ollama 三类端点都能测试通过；发往公网的 `http://` 请求被拦截；Key 不出现在日志和备份中 |
| **M7 文生图（b3）** | ImageGenClient、尺寸适配、接入编辑页 | 生成结果经裁切和抖动后上传 |
| **M8 AI 排版（b4）** | ChatClient（SSE）、HTML 提取、渲染器、溢出重试、HTML 编辑重渲染 | 日程、行程两类输入稳定排版；无 JS 执行、无网络请求 |
| **M9 完善** | 四种语言翻译校对、大屏适配、无障碍（TalkBack、对比度）、错误文案、R8 混淆、签名发布 | Lint 无漏译；平板横屏、折叠屏可用 |

M7 与 M8 互不依赖，可以调换顺序。b4 是你最初提出的核心场景，如果想尽早用上，可以把 M8 提到 M5 之前。

### 测试策略
- `:core:protocol`：JVM 单测 + Python 参考实现生成的测试向量（输入 PNG → 期望 hex）。
- `:core:ble`：用假的 GATT 传输层测试状态机，覆盖忙、超时、写失败重发、低电量等分支。
- `:core:llm`：MockWebServer 测试非流式与 SSE 响应、错误码、超大响应。
- 渲染器：在真机或模拟器上做截图测试，比对固定 HTML 的输出位图。
- UI：Compose UI Test 覆盖主要流程；预测性返回手动测试。

## 10. 风险与待验证项

| 编号 | 风险 | 影响 | 应对 |
|---|---|---|---|
| R1 | 协议细节（`AC 21 CA` 含义、半帧取消后的行为、packetContentBytes 实际值）仅来自代码分析 | 上传失败或卡片状态异常 | M0 实测；卡片端异常时断开重连 |
| R2 | 后台时未挂载到窗口的 WebView 可能不绘制（Chromium 会把不可见的 WebView 视为隐藏） | b4 无法在后台完成渲染 | M0 验证；不行则在后台只完成 LLM 调用，渲染改为用户点开通知或回到 App 时进行 |
| R3 | 3.68 寸卡片的真实分辨率与颜色码映射未确认（300×400 用 `Da`，528×792 用 `Ea`） | 颜色错位 | M0 以纯色测试图验证六种颜色 |
| R4 | 文生图服务商接口不统一，尺寸选项各异；Anthropic 没有文生图接口 | 适配工作量 | b3 v1 只支持 OpenAI Images 兼容接口，客户端留扩展点 |
| R5 | 息屏或 Doze 下 BLE 写入变慢或停滞 | 上传时间变长 | M3 实测，必要时在上传阶段持有短时 WakeLock |
| R6 | 部分厂商系统对前台服务和通知有额外限制 | 后台任务被杀 | 任务状态持久化，可重试；引导用户关闭电池优化（仅说明，不强制） |
| R7 | “Anthropic 兼容”的自建服务和代理实现不一（鉴权头、流式事件字段可能不全） | 个别服务调用失败 | 只用最小字段集；提供“强制 Bearer”选项；M6 用实际要接入的服务测试 |
| R8 | `ACCESS_LOCAL_NETWORK` 是否覆盖回环地址，以及 CGNAT 段（Tailscale）是否算局域网 | 权限申请时机不对 | M6 在 Android 17 真机上实测，按结果调整 §3.13 的判定规则 |

## 11. 已确认的决定

| 问题 | 决定 | 落实位置 |
|---|---|---|
| 界面设计 | 采用 §7 的信息架构 | §7 |
| minSdk | 33 | §0、§1 版本分支表 |
| 生成后的行为 | 默认先预览确认，设置中可开启自动上传 | §3.4、§3.5、§3.12 |
| LLM 接口 | 同时支持 OpenAI 与 Anthropic 兼容接口，按 URL 后缀自动切换；b3 只有 OpenAI Images（Anthropic 无文生图） | §3.11 |
| 局域网自建 LLM | 支持；明文 HTTP 仅限局域网地址 | §3.13、§5、§8 |
| 多卡片 | 可保存多张，同一时间只连接和操作一张 | §3.1 |
