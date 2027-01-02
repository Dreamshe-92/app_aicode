"""Rigid 2D bone-hierarchy puppet builder and reference software renderer.

Math contract (same in Android BonePetView):
- Bone i rest pivot P_i = (px, py) in canvas pixels, parent index p.
- Pose per bone = (rot_deg, tx, ty). Local translation is in parent frame.
- pos_b = pos_p + A_p @ (P_b - P_p + (tx, ty));   A_b = A_p @ Rot(rot_b)
- World map of canvas-rest point v: W_b(v) = A_b @ (v - P_b) + pos_b.
"""
import json
import math
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw, ImageFilter


def cutout_from_white(path):
    cache = Path(str(path) + ".cutcache.png")
    if cache.exists():
        return np.asarray(Image.open(cache).convert("RGBA"))
    im_rgb = Image.open(path).convert("RGB")
    arr = np.asarray(im_rgb)
    near_white = (arr[:, :, 0] > 224) & (arr[:, :, 1] > 224) & (arr[:, :, 2] > 224)
    outside = np.zeros(near_white.shape, dtype=bool)
    outside[0, :] = near_white[0, :]
    outside[-1, :] = near_white[-1, :]
    outside[:, 0] = near_white[:, 0]
    outside[:, -1] = near_white[:, -1]
    for _ in range(700):
        p = np.pad(outside, 1, mode="constant", constant_values=False)
        neighbors = p[1:-1, :-2] | p[1:-1, 2:] | p[:-2, 1:-1] | p[2:, 1:-1]
        grown = outside | (neighbors & near_white)
        if np.array_equal(grown, outside):
            break
        outside = grown
    a_img = Image.fromarray(np.where(outside, 0, 255).astype(np.uint8), "L")
    a_img = a_img.filter(ImageFilter.MinFilter(3)).filter(ImageFilter.GaussianBlur(0.8))
    af = np.asarray(a_img).astype(np.float32) / 255.0
    af = np.clip((af - 0.16) / 0.76, 0.0, 1.0)
    res = np.dstack([arr, (af * 255).astype(np.uint8)]).astype(np.uint8)
    Image.fromarray(res, "RGBA").save(cache)
    return res


def smooth01(t):
    t = max(0.0, min(1.0, float(t)))
    return t * t * (3.0 - 2.0 * t)


def lerp_keys(keys, t):
    """Piecewise smoothstep interpolation over [(time, value), ...] sorted by time."""
    if not keys:
        return 0.0
    if t <= keys[0][0]:
        return float(keys[0][1])
    for i in range(len(keys) - 1):
        t0, v0 = keys[i]
        t1, v1 = keys[i + 1]
        if t <= t1:
            u = smooth01((t - t0) / max(1e-6, t1 - t0))
            return float(v0 + (v1 - v0) * u)
    return float(keys[-1][1])


class RigBuilder:
    def __init__(self, rgba_canvas):
        self.rgba = rgba_canvas
        self.H, self.W = rgba_canvas.shape[:2]
        self.alpha = rgba_canvas[:, :, 3].astype(np.float32) / 255.0
        self.bones = []  # ordered parent-before-child
        self.bone_index = {}
        self.parts = {}  # slug -> (PIL image, x0, y0)

    def mask_poly(self, pts, soft=1.0):
        m = Image.new("L", (self.W, self.H), 0)
        ImageDraw.Draw(m).polygon(pts, fill=255)
        if soft > 0:
            m = m.filter(ImageFilter.GaussianBlur(soft))
        a = np.asarray(m).astype(np.float32) / 255.0
        return a * self.alpha

    def mask_ellipse(self, box, soft=0.8):
        m = Image.new("L", (self.W, self.H), 0)
        ImageDraw.Draw(m).ellipse(box, fill=255)
        if soft > 0:
            m = m.filter(ImageFilter.GaussianBlur(soft))
        a = np.asarray(m).astype(np.float32) / 255.0
        return a * self.alpha

    def dilate(self, mask, radius=5):
        arr = (mask > 0.2).astype(np.uint8) * 255
        out = np.asarray(Image.fromarray(arr).filter(ImageFilter.MaxFilter(radius * 2 + 1))).astype(np.float32) / 255.0
        return out * self.alpha

    @staticmethod
    def union(*ms):
        out = ms[0]
        for m in ms[1:]:
            out = np.maximum(out, m)
        return out

    def layer(self, mask, fill_hole_mask=None, solid_alpha_mask=None):
        """RGBA full-canvas array for mask; optional hole fill inside solid_alpha_mask."""
        a = np.clip(mask, 0, 1)
        rgb = self.rgba[:, :, :3].astype(np.float32).copy()
        alpha = (a * 255).astype(np.float32)
        if solid_alpha_mask is not None:
            alpha = np.clip(solid_alpha_mask, 0, 1) * 255.0
        out = np.dstack([rgb, alpha]).astype(np.uint8)
        if fill_hole_mask is not None:
            out = self.inpaint_rgb(out, fill_hole_mask > 0.18)
        return out

    @staticmethod
    def inpaint_rgb(rgba, hole_bool, rounds=100):
        out = rgba.astype(np.float32).copy()
        known = (rgba[:, :, 3] > 60) & (~hole_bool)
        fillable = hole_bool & (~known)
        for _ in range(rounds):
            if not fillable.any():
                break
            kf = known.astype(np.float32)
            pk = np.pad(kf, 1, mode="constant")
            cnt = pk[1:-1, 1:-1] + pk[:-2, 1:-1] + pk[2:, 1:-1] + pk[1:-1, :-2] + pk[1:-1, 2:]
            for ch in range(3):
                pl = out[:, :, ch] * kf
                pp = np.pad(pl, 1, mode="constant")
                s = pp[1:-1, 1:-1] + pp[:-2, 1:-1] + pp[2:, 1:-1] + pp[1:-1, :-2] + pp[1:-1, 2:]
                upd = fillable & (cnt > 0)
                out[:, :, ch][upd] = s[upd] / cnt[upd]
            newly = fillable & (cnt > 0)
            known |= newly
            fillable &= ~newly
        res = np.clip(out, 0, 255).astype(np.uint8)
        res[:, :, 3] = rgba[:, :, 3]
        # Light smoothing inside hole region to avoid mottled blocks
        blurred = np.asarray(Image.fromarray(res).filter(ImageFilter.GaussianBlur(4.0))).astype(np.uint8)
        bmask = np.asarray(Image.fromarray((hole_bool * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(3.0))).astype(np.float32) / 255.0
        blend = bmask[:, :, None] * 0.7
        final_rgb = res[:, :, :3].astype(np.float32) * (1 - blend) + blurred[:, :, :3].astype(np.float32) * blend
        final = np.dstack([final_rgb.astype(np.uint8), res[:, :, 3]])
        return final

    def add_bone(self, bid, parent, px, py, img_rgba=None, draw=0, spring=None, extra=None):
        assert bid not in self.bone_index
        if parent is not None:
            assert parent in self.bone_index, f"parent {parent} must be added before {bid}"
        b = {"id": bid, "parent": parent, "px": float(px), "py": float(py), "draw": int(draw)}
        if spring:
            b["spring"] = spring
        if extra:
            b.update(extra)
        if img_rgba is not None:
            ys, xs = np.where(img_rgba[:, :, 3] > 4)
            assert len(xs) > 0, f"empty sprite for {bid}"
            x0, x1 = max(0, int(xs.min()) - 2), min(self.W, int(xs.max()) + 3)
            y0, y1 = max(0, int(ys.min()) - 2), min(self.H, int(ys.max()) + 3)
            sub = Image.fromarray(img_rgba[y0:y1, x0:x1], "RGBA")
            b["img"] = f"{bid}.png"
            b["ix"] = int(x0)
            b["iy"] = int(y0)
            b["iw"] = int(x1 - x0)
            b["ih"] = int(y1 - y0)
            self.parts[bid] = sub
        self.bone_index[bid] = len(self.bones)
        self.bones.append(b)
        return b

    def fk(self, pose):
        """pose: dict bone_id -> (rot_deg, tx, ty). Returns dict bone_id -> 3x3 H matrix."""
        Hs = {}
        pos_map = {}
        A_map = {}
        for b in self.bones:
            bid = b["id"]
            px, py = b["px"], b["py"]
            p = pose.get(bid, (0.0, 0.0, 0.0, 1.0))
            inp = list(p)
            vals = [0.0, 0.0, 0.0, 1.0]
            vals[:len(inp)] = inp
            deg, tx, ty, sy = float(vals[0]), float(vals[1]), float(vals[2]), float(vals[3])
            rad = math.radians(deg)
            cs, sn = math.cos(rad), math.sin(rad)
            R = np.array([[cs, -sn * sy], [sn, cs * sy]], dtype=float)
            parent = b["parent"]
            if parent is None:
                A = R
                pos = np.array([px + tx, py + ty], dtype=float)
            else:
                Ap = A_map[parent]
                pp = self.bones[self.bone_index[parent]]
                A = Ap @ R
                off = np.array([px - pp["px"] + tx, py - pp["py"] + ty], dtype=float)
                pos = pos_map[parent] + Ap @ off
            # H maps canvas-rest point v: A @ (v - P_b) + pos
            t = pos - A @ np.array([px, py], dtype=float)
            H = np.array([[A[0, 0], A[0, 1], t[0]], [A[1, 0], A[1, 1], t[1]], [0.0, 0.0, 1.0]])
            Hs[bid] = H
            A_map[bid] = A
            pos_map[bid] = pos
        return Hs

    def render(self, pose, bg=(244, 239, 229, 255), canvas_size=None, hidden=()):
        W = canvas_size[0] if canvas_size else self.W
        H = canvas_size[1] if canvas_size else self.H
        p2 = dict(pose)
        mouth = float(pose.get("__mouth", 0.0))
        blink = float(pose.get("__blink", 0.0))
        skip_roles = set()
        for b in self.bones:
            role = b.get("role")
            bid = b["id"]
            if role == "mouth_open":
                if mouth < 0.08:
                    skip_roles.add(bid)
                else:
                    old = list(p2.get(bid, (0.0, 0.0, 0.0, 1.0))) + [0.0, 1.0]
                    sy = old[3] if len(old) >= 4 else 1.0
                    p2[bid] = (old[0], old[1], old[2], max(0.15, min(1.3, (0.2 + 0.9 * min(1.0, mouth)) * sy)))
            elif role == "mouth_close":
                if mouth >= 0.12:
                    skip_roles.add(bid)
            elif role == "eye":
                old = list(p2.get(bid, (0.0, 0.0, 0.0, 1.0))) + [0.0, 1.0]
                sy = old[3]
                p2[bid] = (old[0], old[1], old[2], max(0.06, (1.0 - blink) * sy))
        Hs = self.fk(p2)
        out = Image.new("RGBA", (W, H), (0, 0, 0, 0) if bg is None else bg)
        draw_bones = sorted([b for b in self.bones if b.get("img") and b["id"] not in hidden and b["id"] not in skip_roles], key=lambda b: b["draw"])
        for b in draw_bones:
            sub = self.parts[b["id"]]
            M = Hs[b["id"]]
            Minv = np.linalg.inv(M)
            a, bb, c = Minv[0, 0], Minv[0, 1], Minv[0, 2] - b["ix"]
            d, e, f = Minv[1, 0], Minv[1, 1], Minv[1, 2] - b["iy"]
            warped = sub.transform((W, H), Image.AFFINE, (a, bb, c, d, e, f), resample=Image.BICUBIC)
            out.alpha_composite(warped)
        return out

    def export(self, out_dir, name, animations, face_meta=None):
        out = Path(out_dir)
        (out / "img").mkdir(parents=True, exist_ok=True)
        for bid, im in self.parts.items():
            im.save(out / "img" / f"{bid}.png")
        meta = {"name": name, "canvas": [self.W, self.H], "bones": self.bones, "animations": animations}
        if face_meta:
            meta["face"] = face_meta
        (out / "rig.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf-8")
        return meta


def make_lips(W, H, closed_pts, open_box):
    S = 4
    hi_c = Image.new("RGBA", (W * S, H * S), (0, 0, 0, 0))
    ImageDraw.Draw(hi_c).line([(x * S, y * S) for x, y in closed_pts], fill=(82, 38, 46, 255), width=2 * S, joint="curve")
    closed = np.asarray(hi_c.resize((W, H), Image.Resampling.LANCZOS)).copy()

    hi_o = Image.new("RGBA", (W * S, H * S), (0, 0, 0, 0))
    do = ImageDraw.Draw(hi_o)
    x0, y0, x1, y1 = [v * S for v in open_box]
    do.ellipse([x0, y0, x1, y1], fill=(62, 22, 32, 255), outline=(86, 38, 46, 255), width=2 * S)
    do.ellipse([x0 + 6 * S, y0 + 10 * S, x1 - 6 * S, y1 - 1 * S], fill=(196, 104, 116, 255))
    do.rounded_rectangle([x0 + 4 * S, y0 + 2 * S, x1 - 4 * S, y0 + 5 * S], radius=2 * S, fill=(242, 236, 230, 255))
    opened = np.asarray(hi_o.resize((W, H), Image.Resampling.LANCZOS)).copy()
    return closed, opened


def eval_clip(anim, t):
    """Evaluate animation dict at local time t into pose dict for RigBuilder.render."""
    dur = max(0.05, float(anim.get("dur", 2.0)))
    lt = (t % dur) if anim.get("loop", True) else min(t, dur)
    pose = {}
    for bid, tr in anim.get("tracks", {}).items():
        rot = lerp_keys(tr.get("rot", []), lt) if tr.get("rot") else 0.0
        tx = lerp_keys(tr.get("tx", []), lt) if tr.get("tx") else 0.0
        ty = lerp_keys(tr.get("ty", []), lt) if tr.get("ty") else 0.0
        sy = lerp_keys(tr.get("sy", []), lt) if tr.get("sy") else 1.0
        if abs(rot) > 1e-4 or abs(tx) > 1e-4 or abs(ty) > 1e-4 or abs(sy - 1.0) > 1e-4:
            pose[bid] = (rot, tx, ty, sy)
    pose["__mouth"] = lerp_keys(anim.get("mouth", [[0, 0]]), lt) if anim.get("mouth") else 0.0
    pose["__blink"] = lerp_keys(anim.get("blink", [[0, 0]]), lt) if anim.get("blink") else 0.0
    return pose
