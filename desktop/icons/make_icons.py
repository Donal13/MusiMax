"""Draws the app's icon in the sizes Windows and Linux want. Needs PyQt6 and Pillow."""
import io
from pathlib import Path

from PIL import Image
from PyQt6.QtCore import QBuffer, Qt
from PyQt6.QtGui import QImage, QPainter
from PyQt6.QtSvg import QSvgRenderer

HERE = Path(__file__).parent


def draw(size: int) -> Image.Image:
    image = QImage(size, size, QImage.Format.Format_ARGB32)
    image.fill(Qt.GlobalColor.transparent)
    painter = QPainter(image)
    painter.setRenderHint(QPainter.RenderHint.Antialiasing)
    QSvgRenderer(str(HERE / "musimax.svg")).render(painter)
    painter.end()
    data = QBuffer()
    data.open(QBuffer.OpenModeFlag.WriteOnly)
    image.save(data, "PNG")
    return Image.open(io.BytesIO(bytes(data.data()))).convert("RGBA")


draw(256).save(HERE / "musimax.png")
draw(256).save(HERE.parent / "src/main/resources/musimax.png")
sizes = [16, 20, 24, 32, 40, 48, 64, 128, 256]
largest, *others = [draw(s) for s in reversed(sizes)]
largest.save(HERE / "musimax.ico", sizes=[(s, s) for s in sizes], append_images=others)
