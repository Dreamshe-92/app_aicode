# 关银屏Bot（2.8.2 骨骼精模版）

Android 桌面悬浮桌宠，集成 Live2D Cubism、3D GLB 渲染、刚性骨骼木偶动画（人马关节独立骨骼）、AI 对话、本地 TTS 语音与实时口型联动。

本目录与仓库根目录的「石岩桌面天气时间显示」项目相互独立，互不影响。

## 2.8.2 核心特性：骨骼精模（非整图摆动）
新增 OpenGL ES 刚性父子骨骼渲染器 `source/app/src/main/java/com/gyp/desktop/pet/BonePetView.java`，把武将拆成独立透明部件 PNG 挂在骨骼树上按关节旋转，并叠加弹簧物理骨骼与表情同步：

| 形象 | pack ID | 渲染方式 | 骨骼数 | 说明 |
|---|---|---|---|---|
| 关银屏 · Live2D | 9 | Cubism Live2D | - | 原有 Live2D 模型 |
| 关银屏 · 3D | 10 | OpenGL GLB | - | 静态 3D 模型整体旋转/摆动 |
| 关羽赤兔 · 骨骼精模 | 11 | `BonePetView` + `assets/bonerig/guanyu/` | 20 | 四马腿上下两节独立步态、马颈/头、双节马尾弹簧、披风弹簧、骑手三段手臂青龙刀；含 `slash`（过顶劈刀）、`jump`（仰身抬蹄）等 |
| 关羽赤兔 · 3D | 12 | OpenGL GLB | - | 静态 3D 模型整体摆动 |
| 郭嘉 · 骨骼精模 | 13 | `BonePetView` + `assets/bonerig/guojia/` | 19 | 胸腔带动头与手臂、上下臂分节、酒壶/书卷跟手；`toast` 举杯敬酒；自动眨眼 + TTS 实时嘴型 |
| 郭嘉 · 3D | 14 | OpenGL GLB | - | 静态 3D 模型 |
| 王异 · 骨骼精模 | 15 | `assets/bonerig`（`wangyi`） | 19 | 弓步扭身挥剑 `slash`、剑舞 `dance`；自动眨眼 + TTS 实时嘴型 |

主界面「武将小队」点三位武将按钮默认进入 **骨骼精模**；再点同一武将按钮或「当前形态」按钮，在 **骨骼精模 ↔ 3D 立体** 间切换。

## 目录结构
- `source/`：Android 应用源码（Java + 资源 + 骨骼/GLB 资产，基于纯 Android SDK 构建，无需 Gradle 依赖下载）。
- `cubism/`：Live2D Cubism Java Framework 源码与 `Live2DCubismCore` 对应官方 SDK 文件（含官方 `LICENSE-*.md` 许可文本）。
- `bone_rig_src/`：桌面宠物骨骼曲线的 Python 离线参考实现与预览工具（与 Java 端 `BonePetView` 的 FK 矩阵公式一致，见 `rig_common.py` 与 `anims` 采样器）。
- `build_android.py`：Windows 下一键 `aapt2 → javac → d8 → zipalign → apksigner` 构建脚本。
- 骨骼曲线修改方法见下节。

## 如何调整骨骼动作（给后续开发者 / Code Agent）
每个武将的骨骼配置在 `source/app/src/main/assets/bonerig/`（实际路径 `source/app/src/main/assets/bonerig/`）下：
- `guanyu/`、`guojia/`、`wangyi/` 各含 `rig.json` 与 `img/<boneId>.png`。
- `rig.json` 中：
  - `canvas`：原始画布像素宽高 `[W, H]`。
  - `bones`：按父先子后顺序排列的骨骼数组。字段：`id`、`parent`、`px, py`（旋转枢轴在静止画布中的坐标）、`ix, iy, iw, ih`（部件贴图放置位置与尺寸）、`draw`（绘制层级，小先画）、可选 `role`（`eye` 眨眼、`mouth_open` / `mouth_close` 说话切换）和 `spring`（`k` 刚度、`c` 阻尼、`gain` 弹簧受父骨骼角速度驱动系数）。
  - `animations`：动作片段字典，格式为 `{ "dur": 秒, "loop": true/false, "keys": [ { "t": 秒, "pose": {...} } ] }`，实际 `pose` 结构示例：

```json
{"dur": 2.0, "loop": false, "keys": [
  {"t": 0.0, "pose": {}, "mouth": 0.0, "blink": 0.0},
  {"t": 0.4, "pose": {"arm_b_up": [-38, 0, 0], "arm_b_fore": [-34, 0, 0]}, "mouth": 0.5, "blink": 0.0}
]}
```
- `pose` 每个骨骼值是 `[角度(度), x位移(画布像素), y位移(画布像素)]`；未列出的骨骼默认为 `[0, 0, 0]`。插值为分段 smoothstep，非循环片段播完自动 0.2s 交叉淡化回 `idle`。
- 修改 `rig.json` 无需重新生成 Python 资产，直接重新运行 `build_android.py` 打包安装即可生效。推荐先用 `bone_rig_src/rig_common.py` 离线渲染关键帧确认关节不撕裂、武器不脱手。

## 本地构建（无 Gradle）
环境要求：JDK（脚本在 JDK 21 上验证）、Android SDK（`platforms;android-34`、`build-tools;35.0.0`）。Live2D Cubism 文件已随仓库放在 `cubism/`。

1. 设置环境变量：
   - `JAVA_HOME` 指向 JDK 目录
   - `ANDROID_HOME` 指向 Android SDK 目录
2. 生成你自己的签名密钥（本仓库出于安全**不包含作者的私钥文件与密码**）：
   ```bash
   keytool -genkeypair -v -keystore source/keystore/guanyinpin.keystore -storetype PKCS12 \
     -keyalg RSA -keysize 2048 -validity 10000 -alias guanyinpin
   ```
3. 设置签名环境变量（不会写入仓库）：
   - `GYP_KEYSTORE`（可选，默认 `source/keystore/guanyinping.keystore`，大小写按你文件名一致即可）
   - `GYP_KEYSTORE_PASS`（密钥库密码）
   - `GYP_KEY_PASS`（可选，默认同库密码）
   - `GYP_KEY_ALIAS`（可选，默认 `guanyinping`）

4. 构建：
   ```bash
   python build_android.py
   ```
   产物输出到 `dist/` 目录。

## 预编译 APK 说明
`apk/` 目录内附带了 2.8.2 预编译安装包，方便直接安装体验。注意：它使用作者本地私钥签名，与你本地新生成的 keystore 签名不同。如果要覆盖安装官方预编译包，请保留原包；如果改用本地自签名包替换预编译包，请先卸载旧版（卸载会清除 app 内保存的 AI Key 与桌宠位置设置）。

## 版权与许可
- 关银屏 Live2D 模型与相关角色资产遵循其原有授权约定；关羽、郭嘉、王异形象参考自公开立绘素材（网易《率土之滨》相关角色），仅用于个人学习与非商业桌面娱乐。
- Live2D Cubism 部分遵循目录内附带的 Live2D 官方许可协议（`cubism/LICENSE-*.md`）。
- 签名密钥文件与密码不随本公开仓库分发；请勿将任何私钥提交到公开仓库。
