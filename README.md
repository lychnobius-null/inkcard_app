# InkCard

一款面向六色电子墨水屏卡片（BLE）的开源 Android 配套应用，使用 Kotlin、Jetpack Compose 与 Material 3 构建。

> [!NOTE]  
> 本项目是一个独立开发的开源第三方客户端，旨在实现与特定硬件设备的互操作，并提供额外的功能。
> 
> 本项目与设备原厂（弘毅云佳 / Holyiot）不存在隶属、授权或其他官方关联关系。
>
> 本项目仅用于连接及管理用户有权使用的设备。请遵守适用法律法规，并自行承担设备操作风险。

## 主要功能

- **蓝牙配对与传图**：基于 Android `CompanionDeviceManager` 与 Nordic BLE（NUS）协议连接六色墨水屏卡片（当前支持 `528×792` 与 `300×400` 规格），支持读取设备信息、电量、实时传输进度、上传时静默旋转 180° 以及自定义蓝牙名称正则 / 服务 UUID 过滤。
- **墨水屏图片编辑**：支持相册选图与系统分享导入，提供裁切/旋转/翻转、亮度/对比度/饱和度/阴影/高光/动态范围压缩/锐化调整、场景预设与自动参数推荐，以及多种墨水屏专用算法（Floyd–Steinberg、Atkinson、Bayer 8×8、蓝噪声抖动；纯色与 Spectra 6 校准调色板；RGB / CIE Lab / 色度优先匹配；蛇形扫描与图文保护掩码）。
- **AI 排版与 AI 生图**：
  - **AI 排版**：接入 OpenAI Chat Completions / Anthropic Messages 兼容接口，支持思考模式、可选上传参考图片（多模态）与本地离线 HTML 渲染及二次编辑。
  - **AI 生图**：接入 OpenAI Images 兼容接口生成卡片图像，支持多配置管理、自定义提示词模板与常见服务商快速填入。
- **历史记录与多语言**：本地保存原图、缩略图与六色结果，支持置顶、原图/卡片视图切换、多选删除与容量上限自动清理；内置简体中文、繁体中文、English、日本語四套界面语言与浅色/深色/动态取色主题。

## 模块结构

| 模块 | 说明 |
| --- | --- |
| `:app` | 主应用 UI（Compose + Material 3 + Navigation 3）、任务队列与前台服务 |
| `:core:protocol` | 六色编码、分包、Xiao 协议帧编解码、图像调整与抖动量化算法 |
| `:core:ble` | `CompanionDeviceManager` 配对、Nordic BLE 传输与连接状态管理 |
| `:core:render` | 图片解码/缩放裁剪与离屏 `WebView` HTML 渲染管线 |
| `:core:llm` | OpenAI / Anthropic 流式对话（含多模态图片输入）与生图客户端 |
| `:core:data` | Room 数据库、DataStore 设置持久化、Keystore 密钥加密与历史文件管理 |

## 编译方式

### 环境要求
- **JDK**：17 及以上（推荐使用 JDK 21）
- **Android SDK**：`compileSdk = 37`，`minSdk = 33`（Android 13+）

### 常用命令

```bash
# 运行单元测试
./gradlew :core:protocol:test :core:llm:test testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug
# 输出路径：app/build/outputs/apk/debug/app-debug.apk

# 构建 Release APK（启用 R8 混淆与资源压缩）
./gradlew :app:assembleRelease
# 输出路径：app/build/outputs/apk/release/app-release.apk
```

### Release 签名配置（可选）

`app/build.gradle.kts` 会优先读取环境变量，其次读取项目根目录的 `local.properties`（已被 `.gitignore` 忽略）。未配置时将生成未签名 Release 包；配置以下四个字段即可自动完成签名：

```properties
RELEASE_STORE_FILE=/path/to/inkcard-release.jks
RELEASE_STORE_PASSWORD=your_store_password
RELEASE_KEY_ALIAS=inkcard
RELEASE_KEY_PASSWORD=your_key_password
```

## 第三方库与参考

### 主要依赖库
- **AndroidX / Jetpack**：Jetpack Compose & Material 3、Navigation 3、Room、DataStore Preferences、WebKit、Lifecycle、Activity Compose
- **依赖注入与异步**：[Dagger Hilt](https://dagger.dev/hilt/)、[Kotlinx Coroutines](https://github.com/Kotlin/kotlinx.coroutines)、[Kotlinx Serialization](https://github.com/Kotlin/kotlinx.serialization)
- **蓝牙通信**：[Nordic Android BLE Library (`ble-ktx`)](https://github.com/NordicSemiconductor/Android-BLE-Library)
- **网络与图片加载**：[OkHttp](https://square.github.io/okhttp/)（含 `okhttp-sse`）、[Coil 3 (`coil-compose`)](https://coil-kt.github.io/coil/)
- **测试**：JUnit 5 (Jupiter)、Turbine、OkHttp MockWebServer

### 算法与配色参考
- 墨水屏色域投影、线性光覆盖率抖动（Bayer / 蓝噪声）、CIE L\*a\*b\* 动态范围压缩、S 曲线影调、图文保护掩码及自动场景推荐参考并移植自 [epdoptimize](https://github.com/Utzel-Butzel/epdoptimize)。
- Spectra 6 校准调色板参考了开源社区 Spectra 6 实测与 `aitjcize` 参考色表。
