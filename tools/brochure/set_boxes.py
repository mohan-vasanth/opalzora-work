"""Finishes the bleed PDF: crops each page to exactly <media_w_mm> x <media_h_mm> (centred), then sets
CropBox = BleedBox = MediaBox and TrimBox = MediaBox inset by <bleed_mm> on every side.

Usage: python -I set_boxes.py <pdf> <media_w_mm> <media_h_mm> <bleed_mm>
Needs `pypdf` (install it in an isolated virtual environment, not into frontend/ or backend/).
"""
import os
import sys

from pypdf import PdfReader, PdfWriter, Transformation
from pypdf.generic import RectangleObject

PT_PER_MM = 72.0 / 25.4
path = sys.argv[1]
media_w, media_h, bleed_mm = (float(v) for v in sys.argv[2:5])
want_w, want_h, bleed = media_w * PT_PER_MM, media_h * PT_PER_MM, bleed_mm * PT_PER_MM

reader = PdfReader(path)
writer = PdfWriter(clone_from=reader)
for page in writer.pages:
    mb = page.mediabox
    dx, dy = (float(mb.width) - want_w) / 2.0, (float(mb.height) - want_h) / 2.0
    if dx < -0.01 or dy < -0.01:
        raise SystemExit(f'sheet {float(mb.width):.2f} x {float(mb.height):.2f} pt is smaller than the wanted {want_w:.2f} x {want_h:.2f} pt')
    # move the cropped area to the origin so every box starts at 0,0
    page.add_transformation(Transformation().translate(-(float(mb.left) + dx), -(float(mb.bottom) + dy)))
    left, bottom, right, top = 0.0, 0.0, want_w, want_h
    page.mediabox = RectangleObject([left, bottom, right, top])
    page.cropbox = RectangleObject([left, bottom, right, top])
    page.bleedbox = RectangleObject([left, bottom, right, top])
    page.trimbox = RectangleObject([left + bleed, bottom + bleed, right - bleed, top - bleed])
tmp = path + '.tmp'
with open(tmp, 'wb') as fh:
    writer.write(fh)
os.replace(tmp, path)
print(f'cropped {len(writer.pages)} pages to {media_w:g} x {media_h:g} mm; TrimBox inset {bleed_mm:g} mm on every side')
