"""Build PDF illustrations from existing category assets and documented workflows."""
from __future__ import annotations

import math
from pathlib import Path

import fitz

NAVY = (0.09, 0.20, 0.29)
BLUE = (0.22, 0.43, 0.68)
GREEN = (0.35, 0.58, 0.16)
MUTED = (0.40, 0.46, 0.51)
PALE = (0.94, 0.96, 0.98)
LINE = (0.82, 0.87, 0.90)


class Canvas:
    def __init__(self, width: int, height: int, font_path: Path):
        self.doc = fitz.open()
        self.page = self.doc.new_page(width=width, height=height)
        self.page.insert_font(fontname="figurefont", fontfile=str(font_path))
        self.font = fitz.Font(fontfile=str(font_path))

    def label(self, rect, text: str, size: float = 20, color=NAVY):
        rect = fitz.Rect(rect)
        lines = []
        for paragraph in text.split("\n"):
            line = ""
            for char in paragraph:
                if line and self.font.text_length(line + char, fontsize=size) > rect.width - 12:
                    lines.append(line)
                    line = char
                else:
                    line += char
            lines.append(line)
        line_height = size * 1.35
        if len(lines) * line_height > rect.height + 1:
            raise ValueError(f"Figure text does not fit: {text}")
        baseline = rect.y0 + (rect.height - len(lines) * line_height) / 2 + size
        for line in lines:
            x = rect.x0 + (rect.width - self.font.text_length(line, fontsize=size)) / 2
            self.page.insert_text((x, baseline), line, fontsize=size, fontname="figurefont", color=color)
            baseline += line_height

    def box(self, rect, text: str, fill=PALE, size: float = 20):
        self.page.draw_rect(fitz.Rect(rect), color=LINE, fill=fill, width=1.4)
        self.label(rect, text, size)

    def arrow(self, start, end, color=BLUE):
        self.page.draw_line(start, end, color=color, width=2.5)
        dx, dy = end[0] - start[0], end[1] - start[1]
        length = math.hypot(dx, dy)
        if not length:
            return
        ux, uy = dx / length, dy / length
        points = [end, (end[0] - ux*11 - uy*5, end[1] - uy*11 + ux*5),
                  (end[0] - ux*11 + uy*5, end[1] - uy*11 - ux*5), end]
        self.page.draw_polyline(points, color=color, fill=color)

    def save(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.page.get_pixmap(matrix=fitz.Matrix(2, 2), alpha=False).save(path)
        self.doc.close()


def categories(root: Path, font_path: Path, output: Path):
    canvas = Canvas(800, 600, font_path)
    canvas.label((20, 15, 780, 64), "四类玩偶展示", 26)
    assets = root.parents[1] / "web" / "src" / "assets" / "ai-pals"
    items = [
        ("Claude", "claude/claude分类.png", (1, .95, .90)),
        ("DeepSeek", "deepseek/deepseek分类.png", (.93, .95, 1)),
        ("GPT", "gpt/gpt分类.png", (.95, .94, .98)),
        ("Gemini", "gemini/gemini分类 .png", (1, .93, .97)),
    ]
    for i, (name, relative, color) in enumerate(items):
        x, y = 40 + (i % 2)*370, 80 + (i // 2)*250
        canvas.page.draw_rect(fitz.Rect(x, y, x+350, y+235), color=LINE, fill=color, width=1)
        canvas.page.insert_image(fitz.Rect(x+45, y+12, x+305, y+192), filename=str(assets / relative))
        canvas.label((x+10, y+194, x+340, y+234), name, 23)
    canvas.save(output)


def order_flow(font_path: Path, output: Path):
    c = Canvas(900, 450, font_path)
    c.label((20, 12, 880, 66), "订单状态与售后分支", 26)
    xs = [40, 255, 470, 685]
    labels = ["待支付\n等待付款", "已支付\n等待发货", "已发货\n等待收货", "已完成\n买家已确认"]
    for x, label in zip(xs, labels):
        c.box((x, 95, x+175, 175), label, size=22)
    for i in range(3):
        c.arrow((xs[i]+175, 135), (xs[i+1], 135))
    c.label((645, 58, 897, 91), "最后一步需买家确认收货", 16, MUTED)
    c.arrow((127, 175), (127, 290))
    c.label((35, 205, 220, 264), "取消或支付超时", 17, MUTED)
    c.box((40, 290, 215, 375), "已取消\n未支付订单", (.97, .95, .93), 21)
    c.arrow((342, 175), (342, 290))
    c.label((248, 205, 438, 265), "申请退款", 18, MUTED)
    c.box((255, 290, 430, 375), "退款待审核\n暂停发货", (.99, .97, .89), 21)
    c.arrow((430, 332), (685, 332))
    c.label((438, 277, 680, 320), "审核同意且退款成功", 17, MUTED)
    c.box((685, 290, 860, 375), "已退款\n申请不等于到账", (.93, .97, .91), 20)
    c.label((40, 391, 860, 437), "秒杀排队中仍需等待最终结果，生成订单后才进入支付。", 18, MUTED)
    c.save(output)


def logistics_chart(font_path: Path, output: Path):
    c = Canvas(920, 600, font_path)
    stages = ["出库", "揽收", "运输", "到站", "派送", "模拟签收"]
    hours = [0, 1, 6, 24, 36, 48]
    c.label((30, 8, 890, 54), "模拟物流：节点到达时间", 25)
    left, right, top, bottom = 95, 875, 78, 248
    for tick in [0, 12, 24, 36, 48]:
        y = bottom - tick / 48 * (bottom-top)
        c.page.draw_line((left, y), (right, y), color=LINE, width=.7)
        c.label((35, y-14, 88, y+14), str(tick), 16, MUTED)
    c.label((8, 38, 88, 62), "小时", 17, MUTED)
    for i, (stage, hour) in enumerate(zip(stages, hours)):
        x = left + 40 + i*127
        y = bottom - hour / 48 * (bottom-top)
        if hour:
            c.page.draw_rect(fitz.Rect(x, y, x+54, bottom), color=None, fill=BLUE)
        else:
            c.page.draw_circle((x+27, bottom), 3, color=BLUE, fill=BLUE)
        c.label((x-10, y-28, x+64, y-2), str(hour), 17, NAVY)
        c.label((x-22, bottom+6, x+78, bottom+42), stage, 17, MUTED)
    c.label((30, 307, 890, 348), "模拟节点与发货后时间的对应关系", 23)
    left, right, top, bottom = 120, 875, 370, 528
    for i, stage in enumerate(stages):
        y = bottom - i / 5 * (bottom-top)
        c.page.draw_line((left, y), (right, y), color=LINE, width=.7)
        c.label((8, y-14, 108, y+14), stage, 16, MUTED)
    positions = [(left + hour / 48*(right-left), bottom - i / 5*(bottom-top)) for i, hour in enumerate(hours)]
    for start, end in zip(positions, positions[1:]):
        c.page.draw_line(start, end, color=GREEN, width=2.3)
    for i, (x, y) in enumerate(positions):
        c.page.draw_circle((x, y), 4.5, color=GREEN, fill=GREEN)
        # Offset early points to keep 0 / 1 / 6 hour labels readable.
        label_y = y-33 if i % 2 or i == 0 else y+9
        c.label((x-27, label_y, x+36, label_y+27), str(hours[i]), 16, NAVY)
    for hour in [0, 12, 24, 36, 48]:
        x = left + hour / 48*(right-left)
        c.label((x-27, 546, x+27, 575), str(hour), 16, MUTED)
    c.label((360, 568, 670, 598), "发货后时间（小时）", 17, MUTED)
    c.save(output)


def refund_flow(font_path: Path, output: Path):
    c = Canvas(800, 570, font_path)
    c.label((20, 10, 780, 56), "退款申请：先确认，再审核", 26)
    c.box((220, 80, 580, 154), "选择本人可退款订单\n已支付、未发货、无待处理申请", size=20)
    c.arrow((400, 154), (400, 192))
    c.box((220, 192, 580, 270), "选择理由并生成确认卡片\n有效期5分钟，尚未提交", (.95, .97, 1), 20)
    c.arrow((400, 270), (400, 302))
    c.page.draw_polyline([(400, 302), (500, 350), (400, 398), (300, 350), (400, 302)],
                         color=BLUE, fill=(.94, .96, .99), width=1.5)
    c.label((321, 321, 480, 377), "确认提交？", 20)
    c.arrow((300, 350), (215, 350))
    c.label((223, 318, 293, 346), "否", 18)
    c.box((30, 312, 215, 394), "取消或过期\n不提交申请", (.98, .95, .94), 20)
    c.arrow((500, 350), (588, 350))
    c.label((504, 318, 579, 346), "是", 18)
    c.box((588, 312, 775, 394), "退款申请待审核\n暂停发货", (.99, .97, .89), 19)
    c.arrow((681, 394), (681, 460))
    c.label((490, 411, 790, 451), "管理员审核同意且退款成功", 17, MUTED)
    c.box((588, 460, 775, 535), "已退款\n以支付结果为准", (.93, .97, .91), 19)
    c.label((35, 456, 535, 540), "提交申请不会立即退款。\n到账时间以支付渠道实际记录为准。", 20, MUTED)
    c.save(output)


def support_flow(font_path: Path, output: Path):
    c = Canvas(900, 450, font_path)
    c.label((20, 10, 880, 61), "联系人工客服与工单处理", 26)
    boxes = [(35, 100, 220, 180), (250, 100, 435, 180), (465, 100, 650, 180), (680, 100, 865, 180)]
    for rect, label in zip(boxes, ["联系人工客服\n游客先登录", "填写标题和问题\n可关联本人订单", "可选附近期对话\n最近10轮", "提交人工工单\n等待管理员接单"]):
        c.box(rect, label, size=20)
    for i in range(3):
        c.arrow((boxes[i][2], 140), (boxes[i+1][0], 140))
    c.arrow((773, 180), (773, 290))
    c.label((670, 211, 882, 264), "等待时可补充消息", 17, MUTED)
    c.box((680, 290, 865, 365), "人工实时交流\n原客服窗口继续", size=20)
    c.arrow((680, 328), (465, 328))
    c.box((280, 290, 465, 365), "标记已解决\n保留历史记录", (.93, .97, .91), 20)
    c.label((30, 288, 250, 373), "新的问题\n另建工单", 20, MUTED)
    c.label((35, 394, 865, 442), "每人最多5个未解决工单。人工交流不依赖AI模型生成。", 20, MUTED)
    c.save(output)


def build_visuals(root: Path, font_path: Path):
    output = root / "figures"
    categories(root, font_path, output / "01-product-categories.png")
    order_flow(font_path, output / "02-order-flow.png")
    logistics_chart(font_path, output / "03-logistics-timing.png")
    refund_flow(font_path, output / "04-refund-flow.png")
    support_flow(font_path, output / "05-support-flow.png")
