#!/usr/bin/env python3
"""六色墨水屏名片图像编码参考实现（Xiao/New 协议，colorType=4）。

对应 MemoInk app-service.js 中的 BitmapToByteArrayUtils:
  - bitmapToBytesForXiaoSixColorColumnScan  (列扫描 4bit 打包)
  - getProtocolPackets                      (AC 02 seqHi seqLo 分包)
  - getColorCode                            (最近欧氏距离量化)

核心编码只依赖标准库；读图片/生成预览需要 Pillow (pip install pillow)。

用法:
  python3 inkcard_sixcolor.py photo.png --width 528 --height 792 \
      --packet-bytes 432 --out packets.hex --preview preview.png
"""

import argparse
import math

# 基色表 Ba：index -> RGB（量化用）
PALETTE = [
    (0, 0, 0),        # 0 黑
    (255, 255, 255),  # 1 白
    (255, 255, 0),    # 2 黄
    (255, 0, 0),      # 3 红
    (0, 0, 255),      # 4 蓝
    (0, 255, 0),      # 5 绿
]

# 调色板索引 -> 设备色码。蓝/绿的码值与索引不同。
MAP_EA = [0, 1, 2, 3, 5, 4]  # 528x792
MAP_DA = [0, 1, 2, 3, 5, 6]  # 300x400

# 这个编码器在原 App 中只用于这两个分辨率；其他尺寸走别的编码器。
SUPPORTED_SIZES = {(528, 792), (300, 400)}

DEFAULT_PACKET_CONTENT_BYTES = 192  # App 内默认值 Pa；实际应取能力回包里的值


def color_map_for(width, height):
    return MAP_DA if (width, height) == (300, 400) else MAP_EA


def nearest_palette_index(r, g, b):
    """最近欧氏距离；距离相同时取靠前的索引（与 JS 的严格 < 一致）。"""
    best_index, best_dist = 0, None
    for i, (pr, pg, pb) in enumerate(PALETTE):
        d = (r - pr) ** 2 + (g - pg) ** 2 + (b - pb) ** 2
        if best_dist is None or d < best_dist:
            best_index, best_dist = i, d
    return best_index


def encode_six_color(rgb, width, height):
    """把 RGB 像素（行优先，每像素 3 字节）编码为设备图像字节流。

    列优先扫描：外层 x，内层 y 步长 2；上像素放高 nibble，下像素放低 nibble。
    输出长度 = width * ceil(height / 2)。
    """
    if (width, height) not in SUPPORTED_SIZES:
        raise ValueError(f"列扫描编码器只支持 {sorted(SUPPORTED_SIZES)}，收到 {width}x{height}")
    if len(rgb) < width * height * 3:
        raise ValueError(f"像素数据不足：需要 {width * height * 3} 字节，实际 {len(rgb)}")

    cmap = color_map_for(width, height)
    cache = {}

    def devcode(x, y):
        o = (y * width + x) * 3
        key = (rgb[o], rgb[o + 1], rgb[o + 2])
        code = cache.get(key)
        if code is None:
            code = cmap[nearest_palette_index(*key)]
            cache[key] = code
        return code

    out = bytearray(width * math.ceil(height / 2))
    d = 0
    for x in range(width):
        for y in range(0, height, 2):
            top = devcode(x, y)
            bottom = devcode(x, y + 1) if y + 1 < height else 0
            out[d] = (top & 0x0F) << 4 | (bottom & 0x0F)
            d += 1
    return bytes(out)


def decode_six_color(data, width, height):
    """encode_six_color 的逆过程，返回行优先的设备色码列表（用于预览和自测）。"""
    codes = [0] * (width * height)
    d = 0
    for x in range(width):
        for y in range(0, height, 2):
            byte = data[d]
            d += 1
            codes[y * width + x] = byte >> 4
            if y + 1 < height:
                codes[(y + 1) * width + x] = byte & 0x0F
    return codes


def build_image_packets(data, packet_content_bytes=DEFAULT_PACKET_CONTENT_BYTES):
    """按 [0xAC, 0x02, seqHi, seqLo, data...] 分包；seq 为 16bit 大端，从 0 开始。

    Xiao 路径不发前导 [AC 00 face CA] 包（App 调用时 withHeader=false）。
    """
    if packet_content_bytes <= 0:
        raise ValueError("packet_content_bytes 必须为正数")
    count = math.ceil(len(data) / packet_content_bytes)
    if count > 0x10000:
        raise ValueError(f"包数 {count} 超出 16bit 序号范围")
    packets = []
    for seq in range(count):
        chunk = data[seq * packet_content_bytes:(seq + 1) * packet_content_bytes]
        packets.append(bytes([0xAC, 0x02, (seq >> 8) & 0xFF, seq & 0xFF]) + chunk)
    return packets


def load_rgb(path, width, height):
    """读图片 -> 透明部分垫白 -> 居中裁剪缩放到目标尺寸 -> RGB 字节。"""
    from PIL import Image, ImageOps

    img = Image.open(path)
    img = ImageOps.exif_transpose(img)
    if img.mode in ("RGBA", "LA", "P"):
        img = img.convert("RGBA")
        bg = Image.new("RGBA", img.size, (255, 255, 255, 255))
        img = Image.alpha_composite(bg, img)
    img = ImageOps.fit(img.convert("RGB"), (width, height), Image.LANCZOS)
    return img.tobytes()


def save_preview(data, width, height, path):
    """把编码结果还原成屏幕上应显示的颜色，便于核对量化效果。"""
    from PIL import Image

    cmap = color_map_for(width, height)
    code_to_rgb = {code: PALETTE[i] for i, code in enumerate(cmap)}
    codes = decode_six_color(data, width, height)
    pixels = bytearray()
    for c in codes:
        pixels.extend(code_to_rgb.get(c, (255, 0, 255)))  # 未知色码显示为品红
    Image.frombytes("RGB", (width, height), bytes(pixels)).save(path)


def main():
    p = argparse.ArgumentParser(description="六色墨水屏名片图像编码（Xiao 列扫描）")
    p.add_argument("image", help="输入图片路径")
    p.add_argument("--width", type=int, required=True, help="设备宽度（取自 AC 20 CA 能力回包）")
    p.add_argument("--height", type=int, required=True, help="设备高度（取自 AC 20 CA 能力回包）")
    p.add_argument("--packet-bytes", type=int, default=DEFAULT_PACKET_CONTENT_BYTES,
                   help="每包负载 packetContentBytes（取自能力回包，默认 192）")
    p.add_argument("--out", default="packets.hex", help="输出：每行一个数据包的 hex")
    p.add_argument("--preview", help="可选：输出量化后的预览 PNG")
    args = p.parse_args()

    rgb = load_rgb(args.image, args.width, args.height)
    data = encode_six_color(rgb, args.width, args.height)
    packets = build_image_packets(data, args.packet_bytes)

    with open(args.out, "w") as f:
        for pkt in packets:
            f.write(pkt.hex() + "\n")
    if args.preview:
        save_preview(data, args.width, args.height, args.preview)

    print(f"{args.width}x{args.height}: 图像数据 {len(data)} 字节, "
          f"每包 {args.packet_bytes}+4 字节, 共 {len(packets)} 包 -> {args.out}")


if __name__ == "__main__":
    main()
