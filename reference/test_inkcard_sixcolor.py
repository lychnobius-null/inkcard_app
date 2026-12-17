import unittest

from inkcard_sixcolor import (
    MAP_DA, MAP_EA, PALETTE, build_image_packets, decode_six_color,
    encode_six_color, nearest_palette_index,
)


def solid(width, height, rgb):
    return bytes(rgb) * (width * height)


class NearestColor(unittest.TestCase):
    def test_exact_palette_colors(self):
        for i, c in enumerate(PALETTE):
            self.assertEqual(nearest_palette_index(*c), i)

    def test_near_colors(self):
        self.assertEqual(nearest_palette_index(30, 20, 10), 0)     # 近黑
        self.assertEqual(nearest_palette_index(200, 30, 40), 3)    # 近红
        self.assertEqual(nearest_palette_index(250, 240, 20), 2)   # 近黄

    def test_red_yellow_boundary(self):
        # (255,128,0): 到黄 127^2 < 到红 128^2 -> 黄；(255,127,0) 反之 -> 红
        self.assertEqual(nearest_palette_index(255, 128, 0), 2)
        self.assertEqual(nearest_palette_index(255, 127, 0), 3)


class Encode(unittest.TestCase):
    def test_length(self):
        self.assertEqual(len(encode_six_color(solid(528, 792, (255, 255, 255)), 528, 792)), 528 * 396)
        self.assertEqual(len(encode_six_color(solid(300, 400, (0, 0, 0)), 300, 400)), 300 * 200)

    def test_solid_colors_use_device_codes(self):
        # 528x792 用 Ea：蓝=5 绿=4；300x400 用 Da：蓝=5 绿=6
        self.assertEqual(set(encode_six_color(solid(528, 792, (0, 0, 255)), 528, 792)), {0x55})
        self.assertEqual(set(encode_six_color(solid(528, 792, (0, 255, 0)), 528, 792)), {0x44})
        self.assertEqual(set(encode_six_color(solid(300, 400, (0, 255, 0)), 300, 400)), {0x66})
        self.assertEqual(set(encode_six_color(solid(300, 400, (255, 255, 255)), 300, 400)), {0x11})

    def test_column_major_nibble_order(self):
        w, h = 300, 400
        px = bytearray(solid(w, h, (255, 255, 255)))

        def put(x, y, c):
            o = (y * w + x) * 3
            px[o:o + 3] = bytes(c)

        put(0, 0, (0, 0, 0))      # 第 0 列上像素 黑 -> 高 nibble 0
        put(0, 1, (255, 0, 0))    # 第 0 列下像素 红 -> 低 nibble 3
        put(1, 0, (255, 255, 0))  # 第 1 列第一字节高 nibble 黄=2
        data = encode_six_color(bytes(px), w, h)
        self.assertEqual(data[0], 0x03)
        self.assertEqual(data[1], 0x11)            # 第 0 列 y=2,3 白白
        self.assertEqual(data[h // 2], 0x21)       # 第 1 列从 h/2 字节处开始

    def test_roundtrip(self):
        w, h = 528, 792
        px = bytearray()
        for y in range(h):
            for x in range(w):
                px.extend(PALETTE[(x * 7 + y * 3) % 6])
        codes = decode_six_color(encode_six_color(bytes(px), w, h), w, h)
        for y in (0, 1, 395, 791):
            for x in (0, 1, 263, 527):
                self.assertEqual(codes[y * w + x], MAP_EA[(x * 7 + y * 3) % 6])

    def test_rejects_unsupported_size(self):
        with self.assertRaises(ValueError):
            encode_six_color(solid(552, 768, (0, 0, 0)), 552, 768)


class Packets(unittest.TestCase):
    def test_header_and_split(self):
        data = bytes(range(256)) * 4  # 1024 字节
        pkts = build_image_packets(data, 432)
        self.assertEqual(len(pkts), 3)
        self.assertEqual(pkts[0][:4], bytes([0xAC, 0x02, 0x00, 0x00]))
        self.assertEqual(pkts[2][:4], bytes([0xAC, 0x02, 0x00, 0x02]))
        self.assertEqual([len(p) for p in pkts], [436, 436, 1024 - 864 + 4])
        self.assertEqual(b"".join(p[4:] for p in pkts), data)

    def test_seq_big_endian(self):
        pkts = build_image_packets(bytes(300), 1)
        self.assertEqual(pkts[0x0102][:4], bytes([0xAC, 0x02, 0x01, 0x02]))

    def test_full_frame_packet_counts(self):
        self.assertEqual(len(build_image_packets(bytes(528 * 396), 432)), 484)
        self.assertEqual(len(build_image_packets(bytes(300 * 200), 432)), 139)


if __name__ == "__main__":
    unittest.main()
