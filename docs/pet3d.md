# 3D 桌宠渲染（VRM）

> 状态：可用（默认关闭）。入口在桌宠伴生面板的「角色 → 3D 角色（VRM）」，或右键菜单 `3D 角色（VRM）`。

## 1. 能力与边界

已经实现：

- 导入用户自己的 `.vrm`（VRM 1.0 / 0.x），运行时加载；
- 骨骼蒙皮、按包围盒自动取景、脚底对齐；
- 行为 → 骨骼姿态：待机呼吸、走路摆臂迈步、坐窗沿、被拖拽、睡觉、开心弹跳、思考偏头；
- 头/颈看向鼠标（世界空间偏航 + 俯仰）；
- 弹簧骨：头发/裙摆随窗口移动与拖拽甩动；
- 眨眼 + 4 个预设表情（blink / happy / relaxed / aa）与行为联动；
- 轮廓描边（2px，逐帧生成）；
- 透明背景合成进现有桌宠窗，点击穿透、拖拽、坐窗口等全部复用。

未实现：

- 完整 MToon（`shadeColor` / rim / matcap / 内部线稿）；
- 弹簧骨碰撞体（剧烈动作可能穿模）；
- 表情受 libGDX 顶点属性上限约束，目前每 mesh 最多 4 个 morph target。

## 2. 架构

```
Compose 悬浮窗（始终是唯一的透明窗口）
  └─ ImageBitmap ← 每帧读回的 RGBA 帧
        ▲
libGDX 渲染线程 "yiqi-pet3d"（daemon）
  ├─ 隐藏 GLFW 窗口 64×64（只用来拿 GL 上下文，永不显示）
  ├─ gdx-gltf 加载 VRM(GLB) → Scene / SceneManager
  ├─ 每帧：
  │   1) 应用行为姿态（世界空间骨骼旋转）
  │   2) calculateTransforms()
  │   3) 弹簧骨 Verlet 模拟 → 写回节点旋转
  │   4) calculateTransforms()
  │   5) 表情权重 / 眨眼
  │   6) 渲染到 FrameBuffer(256×256, RGBA)
  │   7) createFromFrameBuffer 读回 → 翻转 → ARGB
  │   8) alpha 膨胀描边
  │   9) 生成 Compose ImageBitmap + 命中掩码
  └─ 透明、命中、拖拽、z 序全在主程序侧，与渲染无关
```

关键点：**渲染线程只产出图像**。窗口移动、点击穿透、坐窗口遮挡都由现有的 `DesktopPetWin32` / `PetHitMask` 负责，所以 2D 与 3D 共用同一套桌宠交互。

## 3. 模块清单

| 文件 | 职责 |
|---|---|
| `Pet3dRenderer.kt` | 渲染线程、GLFW/FBO、模型加载、姿态、表情、描边、读回 |
| `VrmPreprocessor.kt` | 解析 GLB、按计划裁剪 morph target、生成缓存文件 |
| `VrmExpressions.kt` | 解析表情绑定、生成「保留集合 + 权重下标」计划 |
| `VrmSpringBones.kt` | 解析 VRM 1.0 / 0.x 弹簧骨链与参数 |
| `DesktopPetController.kt` | `render3d` / `vrmPath` 状态、导入、开关、持久化 |
| `DesktopPetWindow.kt` | 绘制 3D 帧、菜单项、每帧喂视线/行为/窗口速度 |
| `DesktopPetPanelWindow.kt` | 角色 Tab 的 3D 区块（导入/移除/开关/状态） |

## 4. 关键实现与坑

### 4.1 为什么不用 JCEF + three.js

曾做过 spike：JCEF 的离屏渲染（OSR）依赖 JOGL，JOGL 2.4 在本机 NVIDIA 驱动上所有 GL profile 都报 `Unable to determine GraphicsConfiguration`；即便能跑，JCEF 运行时解压后 **371MB**，对效率工具不可接受。

最终选择 **libGDX + LWJGL（离屏 FBO + 读回）**：依赖约 6MB、GL 4.6 正常、420×640 读回实测 **0.33ms/帧**。

### 4.2 骨骼数量

libGDX 默认骨骼上限 24，VRM 动辄 60~90。用 `SceneManager(maxBones)`，当前取 160。

### 4.3 顶点属性上限（16）

gdx-gltf 给每个 morph target 建一个顶点属性。VRM 通常有 60~90 个 blendShape，直接报 `too many vertex attributes`。`VrmPreprocessor` 会按表情计划只保留需要的 target，其余从 glTF JSON 的 `meshes[].primitives[].targets` 里删掉，再重拼 GLB。

预算：基础属性约 12 个（POSITION/NORMAL/TANGENT/UV0/UV1/COLOR/JOINTS/WEIGHTS…），所以每 mesh 最多 4 个 target。缓存文件名带保留集合哈希，计划变了会自动重建。

### 4.4 旋转骨骼没反应

`ModelInstance` 使用自己那份节点副本，必须遍历 `scene.modelInstance.nodes`（不是 `model.nodes`），否则改的是另一份对象。

### 4.5 局部轴 vs 世界轴

VRM 骨骼的局部 Y 往往沿骨头方向，直接改局部欧拉角得到的是「拧」而不是「转」。统一改成世界空间旋转：

```
local' = parentWorld⁻¹ · R_world · parentWorld · baseLocal
```

手臂摆姿时注意乘法顺序：先绕世界 Z 放下，再绕世界 X 前后摆（`R = Rx · Rz`）。

### 4.6 骨骼名匹配

VRM 没有强制命名，但常见 `J_Bip_L_UpperArm` 这类。匹配时：

- 优先包含 `bip`；
- 排除辅助骨：`roll / twist / aim / tops / helper / target / ik / constraint / leaf / end`；
- 左右用 `_l_` / `_r_` / `left` / `right` 判断。

缺骨时自动跳过，不影响其余部位。

### 4.7 弹簧骨

解析 VRM 1.0 `VRMC_springBone.springs[].joints[]` 与 0.x `VRM.secondaryAnimation.boneGroups[]`（兼容 `stiffiness` 拼写）。每个关节模拟尾端位置：

```
惯性 = (tail - prevTail) * (1 - drag)
回弹 = (静止尾端 - tail) * stiffness * 30 * dt
重力 = gravityDir * gravityPower * 3 * dt
外力 = -窗口水平速度 * 0.0006
```

再把「当前方向 → 目标方向」的最短弧旋转写回节点。尾端位移超过骨长 3 倍会钳制，避免数值爆炸。

### 4.8 表情

`VrmExpressions.plan()` 按优先级 `blink → happy → relaxed → aa → angry → sad` 选取，受每 mesh 4 个 target 的预算约束。权重由 `PetBehaviorState` 驱动并做指数平滑；眨眼独立随机（2.2~5 秒一次，0.22 秒闭合→睁开），睡觉时持续闭眼。

gdx-gltf 的 `NodePartPlus.morphTargets` 是 `WeightVector`，着色器直接当 uniform 读，所以只需要 `values[idx] = w`。

### 4.9 描边

读回后在 ARGB 图上做 alpha 膨胀：取 alpha>48 的剪影，向外扩 2 格，只在「扩到但原本透明」的像素写深色。2ms 左右，与模型姿态逐帧对齐。

### 4.10 命中掩码

3D 模式下禁用 2D 立绘掩码，改由渲染器每 6 帧把读回帧的 alpha 采样成 64 列栅格写进 `PetHitMask`，`computeClickThrough` 逻辑不变。

## 5. 配置与调试

`pet.json`：

```json
"renderer3d": false,
"vrmPath": "C:/Users/.../AppData/Roaming/yiqi/pets3d/imported.vrm"
```

Gradle 调试参数（`-P<name>=...`，映射到 `-Dyiqi.*`）：

| 参数 | 作用 |
|---|---|
| `pet3d=1` | 启动即开 3D（默认读配置） |
| `vrm=<path>` | 指定模型路径（覆盖配置） |
| `pose=walk\|sit\|drag\|sleep\|happy…` | 强制某个行为姿势，方便截图 |
| `blink=1` | 强制闭眼 |

## 6. 性能

| 指标 | 数值 |
|---|---|
| 渲染帧 | 256×256 RGBA |
| 帧率 | 30~31 fps（目标 30） |
| 读回 | 0.33 ms/帧 |
| 描边 | ~1~2 ms/帧（CPU） |
| 节点/骨骼 | 示例模型 171 节点 / 83 骨骼 / 22 弹簧链 79 关节 |
| 打包体积 | app-image 149MB（含 JRE），gdx-gltf + LWJGL 约 6MB |

## 7. 已知限制与后续

1. **完整 MToon**：需要替换 gdx-gltf 的 `ShaderProvider`，自写 toon 着色器（暗部色、rim、matcap、内部线稿），预计 2~3 天。
2. **弹簧骨碰撞体**：解析 `colliders/colliderGroups`，做球体碰撞与扫掠，预计 1~2 天。
3. **更多表情**：先精简基础顶点属性（多余 UV/TANGENT），才能把预算提到 6~8 个。
4. **VRM 0.x 朝向**：目前用 JSON 里是否含 `VRMC_vrm` 启发式判断，个别模型可能需要手动 180°。
5. **模型授权**：程序只提供加载器，不分发任何模型；用户自行导入，避免 Booth 等平台的再分发限制。
