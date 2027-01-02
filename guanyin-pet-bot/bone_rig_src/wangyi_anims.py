from anims import render_action_sheet

MAP = {
    "root": "root", "chest": "chest", "head": "head",
    "ru": "arm_r_up", "rf": "arm_r_fore", "sw": "prop_sword",
    "lu": "arm_l_up", "lf": "arm_l_fore",
    "lu1": "leg_l_up", "ll1": "leg_l_lo", "lr": "leg_r",
    "cape": "cape", "hb": "hair_back", "mant": "mantle",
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


def wangyi_anims():
    a = {}
    a["idle"] = {"dur": 4.4, "loop": True, "keys": [
        K(0.0, P()),
        K(1.4, P(chest=-1.4, head=2.4, ru=2.5, rf=-3, hb=3, cape=4), 0.0, 1.0),
        K(1.65, P(chest=-1, head=1.5), 0.0, 0.0),
        K(3.0, P(chest=1.2, head=-2, ru=-2.5, rf=3, hb=-3, cape=-4)),
        K(4.4, P()),
    ]}
    a["slash"] = {"dur": 1.9, "loop": False, "keys": [
        K(0.0, P()),
        K(0.38, P(chest=-7, head=-6, ru=24, rf=-24, sw=-8, cape=-8, hb=-5)),
        K(0.68, P(chest=10, head=8, ru=-12, rf=22, sw=14, cape=-12, hb=-8)),
        K(1.0, P(chest=8, head=6, ru=-8, rf=16, sw=10)),
        K(1.9, P()),
    ]}
    a["wave"] = {"dur": 2.4, "loop": False, "keys": [
        K(0.0, P()),
        K(0.5, P(lu=-28, lf=-38, head=6, chest=3, hb=4)),
        K(0.85, P(lu=-30, lf=-22, head=8, chest=3, hb=6), 0.2),
        K(1.2, P(lu=-30, lf=-44, head=6, chest=3, hb=4)),
        K(1.55, P(lu=-28, lf=-22, head=8, chest=3, hb=6)),
        K(2.4, P()),
    ]}
    a["bow"] = {"dur": 2.2, "loop": False, "keys": [
        K(0.0, P()),
        K(0.6, P(chest=13, head=8, ru=8, lu=6, rf=8)),
        K(1.2, P(chest=14, head=9, ru=9, lu=6, rf=9), 0.0, 0.5),
        K(2.2, P()),
    ]}
    a["dance"] = {"dur": 2.6, "loop": False, "keys": [
        K(0.0, P()),
        K(0.3, P(chest=-10, head=8, ru=32, rf=-18, sw=12, lu1=-14, ll1=12, cape=-14, hb=10)),
        K(0.65, P(chest=11, head=-9, ru=-14, rf=24, sw=-12, lu1=10, ll1=-8, cape=-16, hb=-10)),
        K(1.0, P(chest=-11, head=9, ru=28, rf=-22, sw=14, lu1=-16, ll1=14, root=(0, 0, -8), cape=-12, hb=8)),
        K(1.35, P(chest=10, head=-8, ru=-10, rf=20, sw=-10, lu1=12, ll1=-10, cape=-14, hb=-8)),
        K(1.7, P(chest=-8, head=7, ru=20, rf=-12, sw=8, lu1=-8, ll1=6)),
        K(2.6, P()),
    ]}
    a["nod"] = {"dur": 1.3, "loop": False, "keys": [
        K(0.0, P()),
        K(0.3, P(head=11, chest=3)),
        K(0.65, P(head=-4, chest=0)),
        K(0.95, P(head=7, chest=2)),
        K(1.3, P()),
    ]}
    a["shake"] = {"dur": 1.5, "loop": False, "keys": [
        K(0.0, P()),
        K(0.2, P(head=-8, chest=-2)),
        K(0.45, P(head=8, chest=2)),
        K(0.7, P(head=-7, chest=-2)),
        K(0.95, P(head=7, chest=2)),
        K(1.5, P()),
    ]}
    a["jump"] = {"dur": 1.5, "loop": False, "keys": [
        K(0.0, P()),
        K(0.25, P(root=(0, 0, 8), chest=6, lu1=8, ll1=-8)),
        K(0.5, P(root=(0, 0, -105), chest=-5, ru=20, lu=-18, head=-4, lu1=18, ll1=-22, cape=-18)),
        K(0.8, P(root=(0, 0, 0), chest=6, lu1=12, ll1=-14, ru=6)),
        K(1.5, P()),
    ]}
    return a
