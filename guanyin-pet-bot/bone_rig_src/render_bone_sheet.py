import json
import sys
from pathlib import Path
from PIL import Image, ImageDraw
from rig_common import RigBuilder
from anims import sample


def render_sheet(out_dir, anims, spec, crop_box, tw=360, th=270, cols=4):
    out = Path(out_dir)
    meta = json.loads((out / "rig.json").read_text(encoding="utf-8"))
    b = RigBuilder.__new__(RigBuilder)
    b.bones = meta["bones"]
    b.bone_index = {x["id"]: i for i, x in enumerate(b.bones)}
    b.parts = {}
    for x in b.bones:
        if "img" in x:
            b.parts[x["id"]] = Image.open(out / "img" / x["img"])
    b.W, b.H = meta["canvas"]
    meta["animations"] = anims
    (out / "rig.json").write_text(json.dumps(meta, ensure_ascii=False, indent=1), encoding="utf-8")

    rows = len(spec)
    sheet = Image.new("RGB", (tw * cols + 16, (th + 28) * rows + 10), (240, 235, 224))
    dr = ImageDraw.Draw(sheet)
    for r, (clip, label, fracs) in enumerate(spec):
        anim = anims[clip]
        dur = anim["dur"]
        for c, f in enumerate(fracs[:cols]):
            pose = sample(anim, f * dur)
            im = b.render(pose)
            bg = Image.new("RGBA", im.size, (240, 235, 224, 255))
            bg.alpha_composite(im)
            rgb = bg.convert("RGB").crop(crop_box)
            rgb.thumbnail((tw - 8, th - 8))
            ox = 8 + c * tw + (tw - rgb.width) // 2
            oy = 26 + r * (th + 28) + (th - rgb.height) // 2
            sheet.paste(rgb, (ox, oy))
        dr.text((12, 6 + r * (th + 28)), clip, fill=(30, 25, 20))
    dest = out / "anims_preview.jpg"
    sheet.save(dest, quality=90)
    print("saved", dest)
