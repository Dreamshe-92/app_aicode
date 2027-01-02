import json
from pathlib import Path
from PIL import Image, ImageDraw
import sys
sys.path.insert(0, "bone_rig")
from anims import sample
from rig_common import RigBuilder

ASSET = Path("guanyin-pet/source/app/src/main/assets/bonerig")


def parse_clip(dur, loop, body):
    keys = []
    for raw in body.strip().splitlines():
        raw = raw.strip()
        if not raw:
            continue
        parts = [p.strip() for p in raw.split("|")]
        t = float(parts[0])
        pose = {}
        if len(parts) > 1 and parts[1]:
            for item in parts[1].split(";"):
                k, vals = item.split(":")
                nums = [float(v) for v in vals.split(",")]
                while len(nums) < 3:
                    nums.append(0.0)
                pose[k] = nums[:3]
        m = 0.0
        if len(parts) > 2 and parts[2]:
            m = float(parts[2])
        keys.append({"t": t, "pose": pose, "mouth": m, "blink": 0.0})
    return {"dur": dur, "loop": loop, "keys": keys}


CLIPS = {
    "wangyi": {
        "slash": parse_clip(2.0, False, """
0.0 |
0.42 | chest:0,24,-4; head:6,0,0; arm_r_up:-6,0,0; arm_r_fore:-8,0,0; cape:-12,0,0 | 0.0
0.78 | chest:-12,-44,-14; head:-8,0,0; arm_r_up:-28,0,0; arm_r_fore:-42,0,0; cape:16,0,0 | 0.7
1.2 | chest:-10,-34,-10; head:-6,0,0; arm_r_up:-22,0,0; arm_r_fore:-32,0,0; cape:10,0,0 | 0.2
1.95 | | 0.0
"""),
        "dance": parse_clip(2.6, False, """
0.0 |
0.4 | chest:-6,-36,-12; head:-6,0,0; arm_r_up:-26,0,0; arm_r_fore:-38,0,0; cape:-14,0,0 | 0.3
0.85 | chest:6,22,0; head:6,0,0; arm_r_up:-8,0,0; arm_r_fore:-10,0,0; cape:12,0,0 | 0.0
1.3 | chest:-10,-40,-12; head:-8,0,0; arm_r_up:-28,0,0; arm_r_fore:-44,0,0; leg_l_up:-12,0,0; leg_l_lo:10,0,0; cape:-14,0,0 | 0.4
1.8 | chest:4,20,0; head:4,0,0; arm_r_up:-10,0,0; arm_r_fore:-14,0,0; cape:10,0,0 | 0.0
2.6 | | 0.0
"""),
    }
}

GY_JUMP = parse_clip(1.9, False, """
0.0 |
0.32 | root:5,0,12; horse_head:6,0,0; f1_up:-14,0,0; f1_lo:10,0,0 |
0.62 | root:14,0,-95; horse_head:-16,0,0; arm_b_up:-24,0,0; arm_b_fore:-18,0,0; prop_blade:-8,0,0; f1_up:44,0,0; f1_lo:-50,0,0; f2_up:34,0,0; f2_lo:-42,0,0; rider_torso:8,0,0; head:4,0,0; rider_cape:-18,0,0 | 0.6
0.95 | root:10,0,-60; horse_head:-12,0,0; arm_b_up:-20,0,0; arm_b_fore:-16,0,0; f1_up:32,0,0; f1_lo:-36,0,0 |
1.32 | root:5,0,12; horse_head:8,0,0; f1_up:-18,0,0; f1_lo:14,0,0; rider_torso:8,0,0; head:6,0,0 |
1.9 | |
""")

plan = [("wangyi", "slash", CLIPS["wangyi"]["slash"], [0.0, 0.2, 0.38, 0.55, 0.75]),
        ("wangyi", "dance", CLIPS["wangyi"]["dance"], [0.12, 0.28, 0.5, 0.7, 0.85]),
        ("guanyu", "jump", GY_JUMP, [0.0, 0.18, 0.32, 0.5, 0.7])]

for rk, name, anim, fracs in plan:
    ap = ASSET / rk / "rig.json"
    meta = json.loads(ap.read_text(encoding="utf-8"))
    meta["animations"][name] = anim
    ap.write_text(json.dumps(meta, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    op = Path("bone_rig") / ("out_" + rk) / "rig.json"
    om = json.loads(op.read_text(encoding="utf-8"))
    om["animations"][name] = anim
    op.write_text(json.dumps(om, ensure_ascii=False, indent=1), encoding="utf-8")

sheet = Image.new("RGB", (5 * 300 + 20, 3 * 380 + 20), (242, 238, 228))
dr = ImageDraw.Draw(sheet)
for row, (rk, name, anim, fracs) in enumerate(plan):
    ad = ASSET / rk
    meta = json.loads((ad / "rig.json").read_text(encoding="utf-8"))
    b = RigBuilder.__new__(RigBuilder)
    b.bones = meta["bones"]
    b.bone_index = {x["id"]: i for i, x in enumerate(b.bones)}
    b.W, b.H = meta["canvas"]
    b.parts = {}
    for x in b.bones:
        if x.get("img"):
            b.parts[x["id"]] = Image.open(ad / "img" / x["img"]).convert("RGBA")
    for c, f in enumerate(fracs):
        pose = sample(anim, f * anim["dur"])
        im = b.render(pose, bg=None)
        bb = im.getbbox()
        crop = im.crop(bb)
        bg = Image.new("RGBA", crop.size, (242, 238, 228, 255))
        bg.alpha_composite(crop)
        rgb = bg.convert("RGB")
        rgb.thumbnail((290, 335))
        ox = 10 + c * 300 + (290 - rgb.width) // 2
        oy = 32 + row * 380
        sheet.paste(rgb, (ox, oy))
    dr.text((14, 8 + row * 380), rk + " / " + name, fill=(30, 25, 20))
sheet.save("bone_rig/dsl_preview.jpg", quality=90)
print("DSL_SAVED")
