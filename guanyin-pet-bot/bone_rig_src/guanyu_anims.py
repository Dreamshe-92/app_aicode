import math
import json
from pathlib import Path
from PIL import Image, ImageDraw
from anims import sample
from rig_common import RigBuilder

KEYS_LEG = ["f1", "f2", "h1", "h2"]


def kp(root_bone, d):
    pose = {}
    for short, full in d.items():
        pose[full] = (float(d.get(short, 0.0)), 0.0, 0.0)
    return pose


MAP = {
    "root": "root", "hh": "horse_head", "t1": "tail1", "t2": "tail2",
    "rt": "rider_torso", "cape": "rider_cape", "ar": "arm_rein",
    "bu": "arm_b_up", "bf": "arm_b_fore", "bl": "prop_blade", "hd": "head",
    "f1u": "f1_up", "f1l": "f1_lo", "f2u": "f2_up", "f2l": "f2_lo",
    "h1u": "h1_up", "h1l": "h1_lo", "h2u": "h2_up", "h2l": "h2_lo",
}


def P(**kw):
    out = {}
    for k, v in kw.items():
        if isinstance(v, (tuple, list)):
            t = list(v) + [0.0, 0.0]
            out[MAP[k]] = (float(t[0]), float(t[1]), float(t[2]))
        else:
            out[MAP[k]] = (float(v), 0.0, 0.0)
    return out


def K(t, pose, mouth=0.0, blink=0.0):
    return {"t": round(float(t), 3), "pose": pose, "mouth": round(float(mouth), 3), "blink": round(float(blink), 3)}


def gait_clip(dur, amp_up, amp_low, bob, nod_amp, lean):
    """Rotary canter/gallop phase offsets for 4 legs."""
    phases = {"f1": 0.0, "h2": 0.16, "f2": 0.46, "h1": 0.62}
    keys = []
    steps = 12
    for i in range(steps + 1):
        u = i / steps
        t = round(u * dur, 4)
        kw = {"t1": 8.0 * math.sin(2 * math.pi * u), "t2": 12.0 * math.sin(2 * math.pi * u - 0.6)}
        lift = 0.0
        for name, ph in phases.items():
            ang = 2.0 * math.pi * (u + ph)
            su = amp_up * math.sin(ang)
            swing = max(0.0, math.sin(ang + 0.5))
            sl = -amp_low * swing
            kw[name + "u"] = su
            kw[name + "l"] = sl
            lift = max(lift, swing)
        kw["root"] = (1.6 * math.sin(2 * math.pi * u), 0.0, -bob * lift)
        kw["hh"] = (nod_amp * math.sin(2 * math.pi * u - 0.7), 0.0, 0.0)
        kw["rt"] = (lean + 2.4 * math.sin(2 * math.pi * u - 0.4), 0.0, 0.0)
        kw["cape"] = (-8.0 - 6.0 * math.sin(2 * math.pi * u), 0.0, 0.0)
        kw["bu"] = (-lean * 0.8, 0.0, 0.0)
        keys.append(K(t, P(**kw)))
    return {"dur": dur, "loop": True, "keys": keys}


def guanyu_anims():
    a = {}
    a["walk"] = gait_clip(1.6, 13.0, 16.0, 5.0, 4.0, 0.0)
    a["gallop"] = gait_clip(1.05, 25.0, 38.0, 18.0, 7.0, -5.0)
    a["idle"] = {"dur": 4.5, "loop": True, "keys": [
        K(0.0, P()),
        K(1.4, P(hh=4.5, t1=7, t2=10, rt=-1.2, hd=-1.5, cape=-3)),
        K(2.6, P(hh=-2.5, t1=-5, t2=-7, rt=1.0, hd=1.5, cape=2)),
        K(4.5, P()),
    ]}
    a["slash"] = {"dur": 2.0, "loop": False, "keys": [
        K(0.0, P()),
        K(0.4, P(rt=-10, hd=-8, bu=-32, bf=-30, bl=-14, hh=-4)),
        K(0.72, P(rt=14, hd=8, bu=42, bf=18, bl=18, hh=5, cape=-12)),
        K(1.05, P(rt=12, hd=6, bu=36, bf=14, bl=12, hh=4)),
        K(2.0, P()),
    ]}
    a["wave"] = {"dur": 2.3, "loop": False, "keys": [
        K(0.0, P()),
        K(0.5, P(bu=14, bf=12, bl=-16, hd=4, hh=3)),
        K(0.9, P(bu=14, bf=12, bl=-24, hd=-3, hh=-2)),
        K(1.3, P(bu=14, bf=12, bl=-12, hd=4, hh=3)),
        K(1.7, P(bu=12, bf=10, bl=-18, hd=0)),
        K(2.3, P()),
    ]}
    a["dance"] = {"dur": 2.6, "loop": False, "keys": [
        K(0.0, P()),
        K(0.3, P(rt=-12, hd=-10, bu=-26, bf=-20, bl=-10, root=(0, 0, -14), f1u=18, f1l=-20, hh=-5, cape=-10)),
        K(0.65, P(rt=12, hd=10, bu=34, bf=18, bl=16, f2u=18, f2l=-20, hh=5, cape=-8)),
        K(1.0, P(rt=-10, hd=-8, bu=-24, bf=-18, bl=-12, root=(0, 0, -16), h2u=16, h2l=-18, hh=-4, cape=-12)),
        K(1.35, P(rt=12, hd=10, bu=32, bf=20, bl=14, f1u=20, f1l=-22, hh=5)),
        K(1.7, P(rt=-8, hd=-8, bu=-20, bf=-12, bl=-8, hh=-3)),
        K(2.6, P()),
    ]}
    a["nod"] = {"dur": 1.3, "loop": False, "keys": [
        K(0.0, P()),
        K(0.3, P(hd=10, rt=3, hh=6)),
        K(0.65, P(hd=-5, hh=-2)),
        K(0.95, P(hd=7, rt=2, hh=4)),
        K(1.3, P()),
    ]}
    a["shake"] = {"dur": 1.5, "loop": False, "keys": [
        K(0.0, P()),
        K(0.2, P(hd=-8, hh=5)),
        K(0.45, P(hd=8, hh=-4)),
        K(0.7, P(hd=-7, hh=4)),
        K(0.95, P(hd=7, hh=-3)),
        K(1.5, P()),
    ]}
    a["jump"] = {"dur": 1.8, "loop": False, "keys": [
        K(0.0, P()),
        K(0.35, P(root=(6, 0, 12), hh=-6, f1u=-18, f1l=10, f2u=-12, f2l=8)),
        K(0.68, P(root=(-8, 0, -70), hh=8, f1u=32, f1l=-38, f2u=26, f2l=-34, h1u=-20, h1l=-15, h2u=-16, h2l=-12, rt=-8, hd=-6)),
        K(1.15, P(root=(4, 0, 8), hh=-5, f1u=-12, f1l=8, rt=5)),
        K(1.8, P()),
    ]}
    return a
