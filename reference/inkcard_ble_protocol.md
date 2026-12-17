# 墨水屏电子名片 BLE 通信协议

## 1. 总览

| 项 | 值 |
|---|---|
| 物理层 | BLE（GATT），基于 Nordic UART Service (NUS) |
| 芯片/厂商 | 深圳虹源物联 Holyiot，Nordic nRF |
| 命令帧 | `AC <opcode> CA [负载]`，多字节字段**大端** |
| 协议分支 | Legacy（设备回 `91 xx .. 19`） / Xiao-New（设备回 `ac xx ca ..`） |
| 图像 | 最近色量化到设备调色板，**无抖动/无压缩**（Inkcard 另提供抖动选项） |
| 本卡 | 3.68 寸六色屏 → `colorType=4`，走「Xiao 六色列扫描」编码 |

两个 App 的技术栈：

| | Inkcard.apk | MemoInk.apk |
|---|---|---|
| 框架 | Flutter（Dart AOT，`lib/arm64-v8a/libapp.so`） | uni-app/DCloud（`app-service.js`） |
| BLE 库 | flutter_blue_plus（channel `flutter_blue_plus/methods`） | uni BLE API + 原生 bin-bluetooth 插件 |
| 绑定方式 | 蓝牙 / NFC 贴卡（NDEF 文本经 AES-GCM 解密得 MAC） | 蓝牙扫描（按广播名过滤） |

---

## 2. GATT 服务与特征

| UUID | 角色 | 说明 |
|---|---|---|
| `6E400001-B5A3-F393-E0A9-E50E24DCCA9E` | NUS 服务 | 命令与图像主通道 |
| `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` | Write / RX | 手机→卡片（下发命令+图像数据） |
| `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` | Notify / TX | 卡片→手机（回包），需先写 CCCD |
| `00002902-0000-1000-8000-00805F9B34FB` | CCCD | 写 `01 00` 开启 notify |
| `8D53DC1D-1DB7-4CD3-868B-8A527460AA84` | Xiao 标记 / McuMgr SMP | 用于判型；nRF54 固件升级也用它 |
| `0000FE59-...` | Nordic DFU | 传统/安全 DFU（独立升级通道） |
| `0000180F / 00002A19` | Battery Service | 标准电量服务（可选） |

---

## 3. 蓝牙发现与连接流程（首次连接，已确认）

下面是 App 第一次连接卡片的完整时序，综合 MemoInk `api/ble.js`、`pages/send/send.vue` 与 Inkcard（flutter_blue_plus + `BluetoothManager.dart`）确认。

### 3.1 打开适配器 + 扫描

1. `openBluetoothAdapter`。
2. `startBluetoothDevicesDiscovery`，参数：`allowDuplicatesKey: true`、`powerLevel: "high"`、**不按 serviceId 过滤**（Inkcard 版会带目标服务过滤 `_hasTargetServiceFilter`，MemoInk 不带）。
3. 监听 `onBluetoothDeviceFound`，对每个广播设备**按名字**判定是否为目标卡片：
   - `isBadgeDeviceName`：名字大写后含 `IOT`、`INKCARD`、`充电宝`，或匹配 `/MEMOINK.*(7\.?09|13\.?3)/`。
   - 或名字含 `XIAO`（六色新设备家族）。
   - 其他来源要求名字含 `HOLY` 或 `XIAO`。
4. 命中后 `stopBluetoothDevicesDiscovery`。
5. MAC 获取：优先 `deviceId`/`labelMac`，否则从广播 `advertisData` 逐字节**反序**拼出 MAC；或从广播名里正则提取 `xx:xx:...`。

> Inkcard 另支持 NFC 贴卡绑定：读 NDEF Text Record → AES-GCM 解密 → 得到设备 MAC → 按 MAC 连接。

### 3.2 建立连接

6. `createBLEConnection({ deviceId, timeout: 15000 })`。
   - 失败重试：对 `no device / 10008 / 10009 / not found / busy / congest / operate` 类错误退避重试（iOS 间隔 300/500ms，Android `200*n` ms）。
   - 若错误含 `already connected` 视为成功继续。
   - iOS 第 2 次超时会用 `labelMac` 重新发现刷新 deviceId（iOS 的 deviceId 是随机 UUID，非 MAC）。

### 3.3 服务发现 + MTU + 订阅（关键顺序）

7. `getBLEDeviceServices` → 优先定位 NUS 服务 `6E400001`；再对各服务 `getBLEDeviceCharacteristics`。
   - 显式**排除**标准 GATT：服务 `1800/1801/180A/180F`、特征 `2A00/2A01/2A04/2A05`。
   - 选出写特征（`write` 或 `writeNoResponse`）= `6E400002`，通知特征（`notify`）= `6E400003`。
8. `setBLEMTU`：请求值 **Xiao/六色设备 = 500，普通 = 247**（iOS 跳过 setBLEMTU）。
   - 协商后 `packetSize = min(514, mtu-3)`；实际每包负载由后续能力查询的 `packetContentBytes` 决定。
   - 发送间隔 `sendIntervalMs`：Xiao=0、普通 Android=10ms、iOS 视情况 0/1ms。
9. 订阅通知：先 `onBLECharacteristicValueChange` 注册回调，再对 `6E400003` 执行 `notifyBLECharacteristicValueChange({ state: true })`（写 CCCD）。
   - 实测稳健做法：订阅后非 iOS 额外 `sleep 800ms` 再发第一条命令（避免首包丢失）。

### 3.4 初始信息交互

10. 订阅成功后才发第一条命令。典型首命令：
    - Xiao/New（`queryXiaoDeviceInfo`）：`AC FF CA`（查设备信息）→ `AC 20 CA 04 00 00 00 00`（查能力+电量）→ `AC 21 CA`（准备，回包 opcode `0x21` 视为成功）。
    - Legacy：`AC 00 <face> CA`，并监听设备主动上报的 `greet`（含 sn/width/height）。
11. 解析回包得到 `width/height/colorType/packetContentBytes/battery`，据此选择编码器与分包大小。至此连接就绪，可进入传图流程（见 §7、§8）。

### 3.5 断线与重连

- 监听 `onBLEConnectionStateChange`，`connected=false` 时清空 deviceId、拒绝所有 pending，并触发自动重连（按 labelMac 重新发现+连接）。

---

## 4. 命令帧格式

### 4.1 控制帧（变长）

```
byte[0] = 0xAC        固定帧头 (SOF)
byte[1] = opcode      命令码（0x02 专用于“图像数据包”）
byte[2] = 0xCA        固定标记
byte[3..] = 参数      命令相关，变长，大端
```

### 4.2 图像数据帧

```
byte[0] = 0xAC
byte[1] = 0x02        图像数据
byte[2] = seqHi       16bit 大端包序号高字节（从 0 开始）
byte[3] = seqLo       低字节
byte[4..] = data      图像字节流，长度 = packetContentBytes（最后一包可短）
```

三色（Legacy）数据帧在 `[4]=0x02 [5]=0x58` 后接数据、末尾 `0xCA`，每包 160 字节；本六色卡不用此变体。

> **校验**：MemoInk 的 `AC..CA` 帧**无 CRC/校验和**，仅靠帧界定符 + 整图 ACK。Inkcard（Flutter）Dart 内存在 `_checkSum` 函数，可能在某些协议版本的帧尾附校验字节——实现后若卡片不认，优先抓 HCI 日志核对（见 §10）。

---

## 5. 命令码枚举

### 5.1 Xiao / New 协议（六色卡主用，回包 `ac <opcode> ca ..`，成功以 `00` 结尾）

| 命令 (hex) | 含义 | 回包 / 说明 |
|---|---|---|
| `AC FF CA` | 查设备信息（MAC/名字/固件版本） | `ac ff ca ..`，见 §6.2 |
| `AC 20 CA 04 00 <mode> <idxH> <idxL>` | 查能力 + 电量（可指定图片槽 index、mode） | `ac 20 ca ..`，见 §6.1；常用全 0 |
| `AC 2F CA` | 查询是否就绪可传图 | `ac 2f ca <status>`，`status=0` 就绪、`1` 忙 |
| `AC 21 CA` | 清屏 / 准备 | `ac 21 ca .. 00` |
| `AC 02 seqHi seqLo <data>` | 图像数据块 | 无逐包 ACK |
| `AC 03 CA` | 结束包（**仅三色设备发送**，Xiao 六色不发） | `91 02 <st> 19`，`st=00` 成功 |
| `AC 22 CA ..` | 设相框轮播间隔（新固件 3B/旧 2B） | — |
| `AC 30 CA <len> <name 11B 空格补齐>` | 改蓝牙名 | `ac 30 ca <st>`，`00` 成功 |
| `AC 04 CA` | 进 Nordic DFU 升级模式 | 随后断连 |
| `AC 0A CA` | 进 McuBoot(SMP) 升级模式 | 随后断连走 mcumgr |

### 5.2 Legacy 协议（回包 `91 xx .. 19`）

| 命令 (hex) | 含义 | 回包 |
|---|---|---|
| `AC 00 <face> CA` | 查设备信息 / 选显示面 | `91 00 .. 19`，见 §6.3 |
| `AC 05 CA` | 三色电量查询 | 第 8-10 位 hex 为电量 |
| `AC 00 02 CA` | 六色电量查询 | `91 ..`，第 20-22 位 hex 为电量 |
| `AC 01 <face> 02 58 CA` | 三色传图起始 | — |
| `AC 03 CA` | 结束/提交 | `91 02 <st> 19` |
| `AC 07 <len> <name..> CA` | 改蓝牙名 | `/^91 07 xx 19$/` |
| `AC 09 CA` | 查桌牌/固件版本 | 版本回包 |

> 版本探测优先级（Inkcard 升级页同款）：`AC FF CA`（New）→ `91 09 19` → `AC 09 CA`（Legacy）。

---

## 6. 回包解析

设备回包从 `6E400003` notify 送达；MemoInk 以字节流接收后转小写 hex 分发。

### 6.1 能力回包 `ac 20 ca ..`（下标从帧首 0 起算）

| 偏移 | 字段 | 说明 |
|---|---|---|
| `[4]` | screenType | 屏类型 |
| `[5]` | colorType | 颜色类型（**4 = 六色**，映射见 §7.1） |
| `[6..7]` | width | 大端 |
| `[8..9]` | height | 大端 |
| `[10..11]` | packetContentBytes | 每包负载字节数（常见 432/480） |
| `[12]` | battery / busy | `battery = [12] & 0x7F`，`isBusy = [12] & 0x80` |
| `[13]` | isFastSendMode | `==1` 为快速发送模式 |

### 6.2 设备信息回包 `ac ff ca ..`

- `[4..9]` = MAC（6 字节，冒号分隔大写）
- `[10..]` = 名字（可打印 ASCII）
- 固件版本由多策略提取。
- 默认回退能力（读不到时）：**528×792、colorType=4、六色、packetContentBytes=432**。

### 6.3 Legacy 信息回包 `91 00 .. 19`

- ≥18 字节：`screenType=[8] colorType=[9] width=[10..11] height=[12..13] contentBytes=[14..15] battery=[16]`
- ≥12 字节：`screenType=[2] colorType=[3] width=[4..5] height=[6..7] contentBytes=[8..9] battery=[10]`

### 6.4 刷新结果

- `91 02 <st> .. 19` / `ac ..`，`st=0x00` 表示刷新成功。

---

## 7. 六色图像编码（3.68 寸，colorType=4）

> 3.68 寸六色 → 候选分辨率 `300×400` 或 `528×792`，**同一编码器** `bitmapToBytesForXiaoSixColorColumnScan`，仅调色板映射不同。**请以能力回包的真实 width/height 为准**。

### 7.1 colorType → 色数

`{0:2色, 1:3色, 2:4色, 4:6色, 8:7色}`

### 7.2 基色表 `Ba`（用于最近欧氏距离量化）

| index | RGB | 颜色 |
|---|---|---|
| 0 | 0,0,0 | 黑 |
| 1 | 255,255,255 | 白 |
| 2 | 255,255,0 | 黄 |
| 3 | 255,0,0 | 红 |
| 4 | 0,0,255 | 蓝 |
| 5 | 0,255,0 | 绿 |

### 7.3 索引 → 设备色码映射（关键，蓝/绿被换过）

- `width==300`（300×400）：`Da = [0,1,2,3,5,6]` → 蓝=5、绿=6
- 其他（如 528×792）：`Ea = [0,1,2,3,5,4]` → 蓝=5、绿=4

### 7.4 打包（列优先，4bit/像素，2 像素/字节）

```
devcode(x,y) = mapTable[ nearestColorIndex(pixel(x,y), Ba) ]   # mapTable = Da 或 Ea
缓冲区大小  = width * ceil(height/2)
d = 0
for x in 0 .. width-1:            # 外层遍历列
    for y in 0 .. height-1 step 2:   # 内层遍历行，步长 2
        top    = devcode(x, y)
        bottom = (y+1 < height) ? devcode(x, y+1) : 0
        buf[d++] = (top & 0x0F) << 4 | (bottom & 0x0F)   # 高 nibble=上像素
```

- 无 Floyd-Steinberg 抖动、无 RLE/压缩（纯最近色量化）。
- Inkcard 额外可选 `grayscale / Threshold / dither(Floyd-Steinberg)` 及旋转（`rotate180`、四分之一旋转）以适配方向，这些是**发送前的图像预处理**，打包规则不变。
- 图片尺寸必须与设备能力一致，否则 App 直接报“尺寸不一致”。

---

## 8. 分包与发送时序

### 8.1 分包

```
每包 = 4 字节头 + 负载(packetContentBytes)
[0xAC, 0x02, seqHi, seqLo, <data...>]
seq 从 0 递增，16bit 大端：seqHi=seq>>8&0xFF, seqLo=seq&0xFF
包数 = ceil(bufferSize / packetContentBytes)
```

- 可选前导“选面/信息”包：`[0xAC, 0x00, face, 0xCA]`（需要时置于数据包之前）。

### 8.2 写入方式

- Android：优先原生批量写 `writeBatch`，writeType = `writeNoResponse`(1) 或 `write`(0)，批内间隔 `intervalMs`（Xiao 常为 0~1ms）。
- iOS：逐包 `writeBLECharacteristicValue` + `sleep(sendIntervalMs)`。
- 无逐包 ACK，仅靠写回调 / 批量进度。

### 8.3 完整传图时序（Xiao 六色）

对应 MemoInk `sendXiaoImagePackets`：

```
1) AC 20 CA 04 00 <mode> <idxH> <idxL>   查能力（skipCapabilityQuery 时跳过）
2) 轮询 AC 2F CA，最长 15s             回包 hex[6:8]：0=就绪，1=忙（sleep ≤1500ms 重试）；低电直接报错
3) 连续写所有 AC 02 seq <data> 数据包   无逐包 ACK
4) 不发 AC 03 CA；最后一包写完后卡片自行刷新
5) 等 notify 9102<st>..                hex[4:6] 为 st，0=成功
   超时：iOS 30s / Android 90s
```

- `AC 03 CA` 结束包只在 `isThreeColorDevice` 为真时发送（`_shouldSendEndPacketOnce`）。
- Android：6s（Google 机型 15s）内没收到确认时，除非设置了 `waitForCompletionNotify`，否则按成功处理。
- 写失败或确认超时：重建连接，整图重发一次。
- 轮播模式：先发 `AC 21 CA`，再以 `carouselMode: 2` 发图。

---

## 9. 附：与本协议无关的独立通道

- **固件升级**：`AC 04 CA`→Nordic DFU（服务 `FE59`，扫描名含 `dfu`）；`AC 0A CA`→McuMgr/SMP（服务 `8D53DC1D..`，nRF54，image header magic `3D B8 F3 96`）。
- **MemoInk 的 `api/ble_warp.js`（WiFi 相框路径，非本卡）**：另一套服务 `FFF0`(写 `FFF2`/通知 `FFF1`) + 唤醒服务 `F000`/`F001`，走 `+FILE BEGIN/OK` 的 JPG 文件上传，帧头 `A5 5A 01 00` + CRC16(MODBUS, poly 0xA001, init 0xFFFF)。本六色名片**不使用**该路径，仅作区分参考。
- **Inkcard NFC 绑定 / MTP 烧录**：NDEF 文本与口令用 AES-GCM，非普通传图通道。

---

## 10. 自建 App 实现清单

1. 扫描：按广播名（含 `INKCARD`/`IOT`/`XIAO` 等）过滤，取 MAC。
2. 连接：`createBLEConnection` → 发现服务定位 NUS `6E400001` → `setBLEMTU(500)` → 订阅 `6E400003`（写 CCCD）→ 等 ~800ms。
3. 查询：`AC FF CA` + `AC 20 CA 04 00 00 00 00`，解析 width/height/colorType/packetContentBytes/battery。
4. 编码：按 §7 把图片量化+列扫描 nibble 打包（map 表按 width 选 Da/Ea）。
5. 传输：§8 时序，`AC 2F CA` 轮询就绪 → `AC 02` 分包 → 等 `91 02 00`（六色不发 `AC 03 CA`）。

## 11. 待真机验证项

- [ ] 能力回包确认真实分辨率（300×400 还是 528×792）及 `packetContentBytes`。
- [ ] `AC..CA` 帧是否带校验字节（抓 HCI snoop log 对照 Inkcard 的 `_checkSum`）。
- [ ] `colorType=4` 是否对应本卡；六色色码 nibble 的实际显示色序（蓝/绿映射）。
- [ ] 传图前是否必须 `AC 21 CA` / `AC 2F CA`，以及刷新等待的真实超时。
- [ ] 列扫描方向与屏幕物理方向是否需要旋转预处理。

> 抓包建议：安卓「开发者选项 → 启用蓝牙 HCI 信息收集日志」生成 `btsnoop_hci.log`，用 Wireshark 过滤 `btatt`，对照本文档校验每条命令的真实字节。




