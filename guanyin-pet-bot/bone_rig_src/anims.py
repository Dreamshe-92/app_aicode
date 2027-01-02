"""Keyframe animation clips for rigid bone rigs (shared format with Android BonePetView)."""
import math
from PIL import Image, ImageDraw


def smooth(u):
    u = max(0.0, min(1.0, u))
    return u * u * (3.0 - 2.0 * u)


def sample(anim, t, mouth_level=None):
    dur = max(0.05, float(anim["dur"]))
    keys = anim["keys"]
    if anim.get("loop", False):
        tt = t % dur
    else:
        tt = max(0.0, min(t, dur - 0.001)) if t < dur else dur
    # Find segment
    if tt <= keys_t(keys, 0):
        k0 = keys_lerp(keys[0], keys[0], 0.0, mouth_level)
        return k0
    if tt >= keys_t(keys, len(keys) - 1):
        kN = keys_lerp(keys[-1], keys[-1], 0.0, mouth_level)
        return kN
    for i in range(len(keys) - 1):
        t0 = float(keys[i]["t"])
        t1 = float(keys[i + 1]["t"])
        if t0 <= t <= t1:
            u = smooth((t - t0) / max(1e-5, t1 - t0))
            return keys_lerp(keys[i], keys[i + 1], u, mouth_level)
    return keys_lerp(keys[-1], keys[-1], 0.0, mouth_level)


def keys_t(keys, i):
    return float(keys[i]["t"])


def keys_lerp(ka, kb, u, mouth_level=None):
    pose = {}
    ba = ka.get("pose", {})
    bb = kb.get("pose", {})
    ids = set(ba.keys()) | set(bb.keys())
    for bid in ids:
        pa = list(ba.get(bid, bb.get(bid, [0.0, 0.0, 0.0])))
        pb = list(bb.get(bid, ba.get(bid, [0.0, 0.0, 0.0])))
        while len(pa) < 4:
            pa.append(1.0)
        while len(pb) < 4:
            pb.append(1.0)
        rot = pa[0] + (pb[0] - pa[0]) * u
        tx = pa[1] + (pb[1] - pa[1]) * u
        ty = pa[2] + (pb[2] - pa[2]) * u
        sy = pa[3] + (pb[3] - pa[3]) * u
        pose[bid] = (rot, tx, ty, sy)
    m = ka.get("mouth", 0.0) + (kb.get("mouth", 0.0) - ka.get("mouth", 0.0)) * u
    if mouth_level is not None:
        m = mouth_level
    bl = ka.get("blink", 0.0) + (kb.get("blink", 0.0) - ka.get("blink", 0.0)) * u
    pose["__mouth"] = float(m)
    pose["__blink"] = float(bl)
    return pose


def idle_blink_track(t, dur, times):
    for bt in times:
        if abs((t % dur) - bt) < 0.09:
            u = abs((t % dur) - bt) / 0.09
            return max(0.0, 1.0 - u * 1.4)
    return 0.0


def render_action_sheet(b, anims, spec_list, out_path):
    """spec_list: [(clip_name, label, [fractions...]), ...]"""
    cols = 4
    rows = len(spec_list)
    tw, th = 280, 410
    sheet = Image.new("RGB", (tw * cols + 20, th * rows + 34 * rows), (240, 235, 224))
    dr = ImageDraw.Draw(sheet)
    for r, (clip, label, fracs) in enumerate(spec_list):
        anim = anims[clip]
        dur = anim["dur"]
        for c, f in enumerate(fracs):
            t = f * dur
            pose = sample(anim, t)
            im = b.render(pose)
            bg = Image.new("RGBA", im.size, (240, 235, 224, 255))
            bg.alpha_composite(im)
            rgb = bg.convert("RGB").crop((50, 90, 1510, 2260))
            rgb.thumbnail((tw - 8, th - 8))
            ox = 10 + c * tw + (tw - rgb.width) // 2
            oy = 30 + r * (th + 34) + (th - rgb.height) // 2
            sheet.paste(rgb, (ox, oy))
        dr.text((14, 6 + r * (th + 34)), f"{clip}  -  {label}", fill=(25, 22, 20))
    sheet.save(out_path, quality=90)
