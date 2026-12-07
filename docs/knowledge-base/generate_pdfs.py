"""Render the local knowledge Markdown as searchable PDFs with an embedded CJK font.

Requires PyMuPDF (pip install pymupdf). Does not call project services or models.
"""

from __future__ import annotations

import argparse
import re
from dataclasses import dataclass
from pathlib import Path

import fitz
from generate_visuals import build_visuals

ROOT = Path(__file__).resolve().parent
LEFT, RIGHT = 48, 547
BOTTOM = 773
NAVY = (0.09, 0.20, 0.29)
BODY = (0.19, 0.25, 0.29)
MUTED = (0.42, 0.48, 0.52)
ACCENT = (0.62, 0.86, 0.11)


@dataclass
class Entry:
    question: str
    answer: str
    image: Path | None = None
    table: list[list[str]] | None = None


@dataclass
class Section:
    title: str
    entries: list[Entry]


def read_source(path: Path) -> tuple[str, str, list[Section]]:
    """Read the intentionally small Markdown format used in sources/."""
    title = metadata = ""
    sections: list[Section] = []
    question = ""
    answer: list[str] = []
    table_rows: list[list[str]] = []

    def flush() -> None:
        nonlocal question, answer
        if question or answer:
            if not sections:
                raise ValueError(f"Content before section heading: {path.name}")
            sections[-1].entries.append(Entry(question, "".join(answer)))
        question, answer = "", []

    def flush_table() -> None:
        nonlocal table_rows
        if table_rows:
            flush()
            sections[-1].entries.append(Entry("", "", table=table_rows))
            table_rows = []

    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line == "---":
            flush_table()
            continue
        if line.startswith("|") and line.endswith("|"):
            cells = [cell.strip() for cell in line[1:-1].split("|")]
            if not all(re.fullmatch(r"[-: ]+", cell) for cell in cells):
                table_rows.append(cells)
            continue
        flush_table()
        if match := re.fullmatch(r"!\[[^]]*\]\(([^)]+)\)", line):
            flush()
            figure = (path.parent / match.group(1)).resolve()
            if not figure.is_relative_to((ROOT / "figures").resolve()) or not figure.is_file():
                raise ValueError(f"Missing or invalid figure: {figure}")
            sections[-1].entries.append(Entry("", "", image=figure))
            continue
        if line.startswith("# "):
            title = line[2:]
        elif line.startswith("版本："):
            metadata = line
        elif line.startswith("## "):
            flush()
            sections.append(Section(line[3:], []))
        elif line.startswith("### "):
            flush()
            question = line[4:]
        else:
            answer.append(line)
    flush_table()
    flush()
    if not title or not metadata or not sections:
        raise ValueError(f"Missing title, metadata or sections: {path.name}")
    return title, metadata, sections


def wrap(text: str, font: fitz.Font, size: float, max_width: float = RIGHT - LEFT) -> list[str]:
    lines: list[str] = []
    current = ""
    width = 0.0
    for char in text:
        char_width = font.text_length(char, fontsize=size)
        if width + char_width > max_width and current:
            # Keep common closing punctuation away from the start of a line.
            if char in "，。！？：；、）》】”’" and len(current) > 1:
                carry = current[-1]
                lines.append(current[:-1])
                current = carry + char
                width = font.text_length(current, fontsize=size)
            else:
                lines.append(current)
                current, width = char, char_width
        else:
            current += char
            width += char_width
    if current:
        lines.append(current)
    return lines


def render(source: Path, font_path: Path, font: fitz.Font) -> Path:
    title, metadata, sections = read_source(source)
    document = fitz.open()
    document.set_metadata({
        "title": f"Prompt Pals · {title}",
        "author": "Prompt Pals",
        "subject": f"商城客服知识库 · 用户常见问题 · {metadata.split(' | ')[0]}",
        "keywords": "Prompt Pals, 商城, 客服, 知识库",
        "creator": "docs/knowledge-base/generate_pdfs.py",
    })

    def new_page(section_title: str, continued: bool = False) -> tuple[fitz.Page, float]:
        page = document.new_page(width=595.28, height=841.89)
        page.insert_font(fontname="kbfont", fontfile=str(font_path))
        page.draw_rect(fitz.Rect(LEFT, 36, LEFT + 32, 40), color=None, fill=ACCENT)
        page.insert_text((LEFT + 42, 41), "PROMPT PALS", fontsize=10,
                         fontname="helv", color=NAVY)
        page.insert_text((RIGHT - 70, 41), "用户帮助", fontsize=10,
                         fontname="kbfont", color=MUTED)
        page.insert_text((LEFT, 82), title, fontsize=23, fontname="kbfont", color=NAVY)
        page.insert_text((LEFT, 104), metadata, fontsize=9, fontname="kbfont", color=MUTED)
        page.draw_line((LEFT, 119), (RIGHT, 119), color=(0.84, 0.89, 0.91), width=0.6)
        heading = section_title + ("（续）" if continued else "")
        page.insert_text((LEFT, 147), heading, fontsize=16, fontname="kbfont", color=NAVY)
        return page, 174

    for section in sections:
        page, y = new_page(section.title)
        for entry in section.entries:
            if entry.image:
                pix = fitz.Pixmap(entry.image)
                height = min(330, (RIGHT - LEFT) * pix.height / pix.width)
                if y + height + 14 > BOTTOM:
                    page, y = new_page(section.title, continued=True)
                page.insert_image(fitz.Rect(LEFT, y, RIGHT, y+height), filename=str(entry.image))
                y += height + 14
                continue
            if entry.table:
                rows = entry.table
                columns = len(rows[0])
                if not columns or any(len(row) != columns for row in rows):
                    raise ValueError(f"Invalid table in {source.name}")
                column_width = (RIGHT - LEFT) / columns
                wrapped = [[wrap(cell, font, 10.5, column_width-16) for cell in row] for row in rows]
                heights = [max(len(cell) for cell in row)*15+10 for row in wrapped]
                needed = sum(heights)+14
                if needed > BOTTOM - 174:
                    raise ValueError(f"Table too long for one page: {source.name}")
                if y + needed > BOTTOM:
                    page, y = new_page(section.title, continued=True)
                for row_index, (row, height) in enumerate(zip(wrapped, heights)):
                    for column, lines in enumerate(row):
                        x = LEFT + column*column_width
                        page.draw_rect(fitz.Rect(x, y, x+column_width, y+height),
                            color=(.78, .84, .88), fill=(.94, .96, .98) if row_index == 0 else None, width=.7)
                        for line_index, line in enumerate(lines):
                            page.insert_text((x+8, y+16+line_index*15), line, fontsize=10.5,
                                fontname="kbfont", color=NAVY if row_index == 0 else BODY)
                    y += height
                y += 14
                continue
            question_lines = wrap(entry.question, font, 12) if entry.question else []
            answer_lines = wrap(entry.answer, font, 11)
            needed = len(question_lines) * 19 + len(answer_lines) * 18 + 14
            if needed > BOTTOM - 174:
                raise ValueError(f"Entry is too long for a page: {source.name}: {entry.question}")
            if y + needed > BOTTOM:
                page, y = new_page(section.title, continued=True)
            for line in question_lines:
                page.insert_text((LEFT, y), line, fontsize=12, fontname="kbfont", color=NAVY)
                y += 19
            for line in answer_lines:
                page.insert_text((LEFT, y), line, fontsize=11, fontname="kbfont", color=BODY)
                y += 18
            y += 14

    for number, page in enumerate(document, 1):
        page.draw_line((LEFT, 794), (RIGHT, 794), color=(0.84, 0.89, 0.91), width=0.6)
        page.insert_text((LEFT, 815), f"第 {number} / {len(document)} 页", fontsize=9,
                         fontname="kbfont", color=MUTED)
    document.set_toc([[1, section.title, next(
        i + 1 for i, page in enumerate(document) if section.title in page.get_text()
    )] for section in sections])
    document.subset_fonts()
    output = ROOT / "pdf" / source.with_suffix(".pdf").name
    output.parent.mkdir(parents=True, exist_ok=True)
    document.save(output, garbage=4, deflate=True)
    count = len(document)
    document.close()
    print(f"{output.name}: {count} pages, {output.stat().st_size:,} bytes")
    return output


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--font", type=Path, default=Path("C:/Windows/Fonts/simhei.ttf"),
                        help="Path to a font containing Chinese glyphs (default: Windows SimHei).")
    args = parser.parse_args()
    if not args.font.is_file():
        parser.error("Chinese font not found; supply --font with a CJK font file.")
    font = fitz.Font(fontfile=str(args.font))
    build_visuals(ROOT, args.font)
    sources = sorted((ROOT / "sources").glob("*.md"))
    if not sources:
        parser.error("No Markdown sources found in sources/.")
    for source in sources:
        for char in source.read_text(encoding="utf-8"):
            if not char.isspace() and not font.has_glyph(ord(char)):
                raise ValueError(f"Font is missing {char!r} in {source.name}")
        render(source, args.font, font)


if __name__ == "__main__":
    main()
