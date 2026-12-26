package io.github.wufei.yiqi.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.g3d.model.Node
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.math.collision.BoundingBox
import net.mgsx.gltf.loaders.glb.GLBLoader
import net.mgsx.gltf.scene3d.lights.DirectionalLightEx
import net.mgsx.gltf.scene3d.model.NodePartPlus
import net.mgsx.gltf.scene3d.scene.Scene
import net.mgsx.gltf.scene3d.scene.SceneAsset
import net.mgsx.gltf.scene3d.scene.SceneManager
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import kotlin.math.abs

/**
 * 3D 桌宠渲染器（实验）。
 *
 * 架构：libGDX 在独立线程里创建隐藏 GLFW 窗口 → 用 gdx-gltf 加载 VRM(GLB) →
 * 渲染到离屏 FrameBuffer → 读回 RGBA → 转 Compose ImageBitmap。
 * 透明仍由现有 Compose 悬浮窗负责，命中/拖拽/坐窗口逻辑全部复用。
 */
object Pet3dRenderer {

    const val SIZE = 256
    private const val TARGET_FPS = 30

    /** 调试用：-Dyiqi.pose=walk|sit|drag… 强制某个姿势，方便截图验收。 */
    private val FORCED_POSE: PetBehaviorState? = System.getProperty("yiqi.pose")
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { PetBehaviorState.valueOf(it.uppercase()) }.getOrNull() }

    /** 调试用：-Dyiqi.blink=1 一直闭眼，方便截图核对。 */
    private val FORCE_BLINK = System.getProperty("yiqi.blink") == "1"

    /** 描边：在透明背景上做 alpha 膨胀，得到 2px 的深色轮廓。 */
    private const val OUTLINE_WIDTH = 2
    private const val OUTLINE_COLOR = 0xE6141018.toInt()

    val enabled = mutableStateOf(false)
    val status = mutableStateOf("未启动")
    val fps = mutableStateOf(0)

    @Volatile private var frame: ImageBitmap? = null
    @Volatile private var running = false
    @Volatile private var appAlive = false
    @Volatile private var currentModel: String? = null
    @Volatile private var pendingModel: String? = null
    @Volatile private var lookX = 0f
    @Volatile private var lookY = 0f
    @Volatile private var behavior: PetBehaviorState = PetBehaviorState.IDLE
    @Volatile private var motionX = 0f
    @Volatile private var paused = false

    fun setPaused(value: Boolean) {
        paused = value
    }

    fun setBehavior(state: PetBehaviorState) {
        behavior = state
    }

    /** 窗口水平速度（px/s），用于头发/裙摆的惯性。 */
    fun setMotion(vx: Float) {
        motionX = vx.coerceIn(-2500f, 2500f)
    }

    fun latest(): ImageBitmap? = frame

    /**
     * 视线方向，归一化到 [-1, 1]。
     * 由桌宠窗口每帧（约 30Hz）回填，渲染线程读取。
     */
    fun setLook(x: Float, y: Float) {
        lookX = x.coerceIn(-1f, 1f)
        lookY = y.coerceIn(-1f, 1f)
    }

    fun start(modelPath: String, forceReload: Boolean = false) {
        if (!forceReload && running && currentModel == modelPath) return
        pendingModel = modelPath
        if (appAlive) {
            // 换模型：先让旧 app 退出，finally 里会自动拉起新的
            running = false
            status.value = "切换中…"
            runCatching { Gdx.app?.exit() }
        } else {
            launchPending()
        }
    }

    private fun launchPending() {
        val path = pendingModel ?: return
        pendingModel = null
        appAlive = true
        running = true
        currentModel = path
        enabled.value = true
        status.value = "加载中…"
        println("[pet3d] starting with $path")
        val thread = Thread({
            try {
                val config = Lwjgl3ApplicationConfiguration().apply {
                    setTitle("yiqi-pet3d")
                    setWindowedMode(64, 64)
                    setInitialVisible(false)
                    useVsync(false)
                    setForegroundFPS(TARGET_FPS)
                    setIdleFPS(TARGET_FPS)
                    disableAudio(true)
                }
                Lwjgl3Application(PetScene(path), config)
                println("[pet3d] render loop exited")
            } catch (t: Throwable) {
                println("[pet3d] start failed: ${t.message}")
                t.printStackTrace()
                status.value = "启动失败: ${t.message?.take(60) ?: t.javaClass.simpleName}"
            } finally {
                appAlive = false
                running = false
                enabled.value = false
                frame = null
                if (pendingModel != null) launchPending()
            }
        }, "yiqi-pet3d")
        thread.isDaemon = true
        thread.start()
    }

    fun stop() {
        pendingModel = null
        if (!appAlive) {
            running = false
            enabled.value = false
            frame = null
            return
        }
        running = false
        status.value = "已停止"
        runCatching { Gdx.app?.exit() }
    }

    private class PetScene(private val modelPath: String) : ApplicationAdapter() {

        private lateinit var camera: PerspectiveCamera
        private lateinit var sceneManager: SceneManager
        private lateinit var asset: SceneAsset
        private lateinit var scene: Scene
        private lateinit var fbo: FrameBuffer

        private var head: Bone? = null
        private var neck: Bone? = null
        private var chest: Bone? = null
        private var leftUpperArm: Bone? = null
        private var rightUpperArm: Bone? = null
        private var leftLowerArm: Bone? = null
        private var rightLowerArm: Bone? = null
        private var leftUpperLeg: Bone? = null
        private var rightUpperLeg: Bone? = null
        private var leftLowerLeg: Bone? = null
        private var rightLowerLeg: Bone? = null

        private val baseTransform = Matrix4()
        private var modelHeight = 1f
        private val springChains = ArrayList<List<SpringJoint>>()
        private val expressionParts = ArrayList<ExpressionPart>()
        private val expressionWeights = HashMap<String, Float>()
        private var blinkClock = 0f
        private var blinkNext = 3f
        private var blinkT = -1f
        private var blinkValue = 0f

        private var elapsed = 0f
        private var frames = 0
        private var frameCounter = 0
        private var fpsStartNanos = 0L
        private var loggedFirstFrame = false

        private val tmpQ2 = Quaternion()
        private val mParent = com.badlogic.gdx.math.Matrix4()
        private val mRot = com.badlogic.gdx.math.Matrix4()
        private val mTmp = com.badlogic.gdx.math.Matrix4()

        private class Bone(val node: Node, val base: Quaternion) {
            val id: String = node.id ?: ""
        }

        /** 一个带表情权重的网格 part：表情名 → WeightVector 下标。 */
        private class ExpressionPart(
            val part: NodePartPlus,
            val index: Map<String, Int>,
        )

        /** 弹簧骨链上的一个关节：模拟 tail 位置，再把方向差转成骨骼旋转。 */
        private class SpringJoint(
            val node: Node,
            val base: Quaternion,
            val length: Float,
            val restDirParent: Vector3,
            val stiffness: Float,
            val drag: Float,
            val gravity: Vector3,
            val gravityPower: Float,
        ) {
            val tail = Vector3()
            val prevTail = Vector3()
        }

        override fun create() {
            Gdx.app.logLevel = com.badlogic.gdx.Application.LOG_ERROR
            val file = File(modelPath)
            if (!file.isFile) throw IllegalStateException("VRM 不存在: $modelPath")

            val expressionPlan = VrmExpressions.plan(file)
            asset = GLBLoader().load(
                Gdx.files.absolute(VrmPreprocessor.prepare(file, expressionPlan.keep).absolutePath),
            )
            scene = Scene(asset.scene)
            sceneManager = SceneManager(160)
            sceneManager.addScene(scene)

            // 相机自动取景：脚底对齐、整体高度铺满
            val box = BoundingBox()
            scene.modelInstance.calculateBoundingBox(box)
            val center = Vector3()
            box.getCenter(center)
            val height = box.getHeight().coerceAtLeast(0.1f)

            // VRM 0.x 朝向 -Z，需要转 180°
            if (isVrm0(file)) {
                scene.modelInstance.transform.rotate(Vector3.Y, 180f)
            }
            scene.modelInstance.transform.translate(-center.x, -box.min.y, -center.z)

            camera = PerspectiveCamera(30f, SIZE.toFloat(), SIZE.toFloat()).apply {
                position.set(0f, height * 0.52f, height * 2.05f)
                lookAt(0f, height * 0.5f, 0f)
                near = height * 0.01f
                far = height * 8f
                update()
            }
            sceneManager.setCamera(camera)
            sceneManager.environment.add(
                DirectionalLightEx().apply {
                    direction.set(0.5f, -1f, 0.8f).nor()
                    color.set(1f, 0.98f, 0.95f, 1f)
                },
            )
            sceneManager.environment.add(
                DirectionalLightEx().apply {
                    direction.set(-0.6f, -0.4f, -0.7f).nor()
                    color.set(0.45f, 0.6f, 0.9f, 1f)
                },
            )
            sceneManager.setAmbientLight(1.35f)
            sceneManager.updateViewport(SIZE.toFloat(), SIZE.toFloat())

            // 找头部/颈部/胸部骨骼（VRM 常用 J_Bip_C_Head 之类的命名）
            // 注意：要遍历 instance 的节点（不是 model.nodes），否则旋转的是另一份副本
            val nodes = ArrayList<Node>()
            scene.modelInstance.nodes.forEach { collectNodes(it, nodes) }
            head = findBone(nodes, "head")
            neck = findBone(nodes, "neck")
            chest = findBone(nodes, "chest") ?: findBone(nodes, "spine")
            leftUpperArm = findSideBone(nodes, "upperarm", 'l')
            rightUpperArm = findSideBone(nodes, "upperarm", 'r')
            leftLowerArm = findSideBone(nodes, "lowerarm", 'l') ?: findSideBone(nodes, "forearm", 'l')
            rightLowerArm = findSideBone(nodes, "lowerarm", 'r') ?: findSideBone(nodes, "forearm", 'r')
            leftUpperLeg = findSideBone(nodes, "upperleg", 'l') ?: findSideBone(nodes, "thigh", 'l')
            rightUpperLeg = findSideBone(nodes, "upperleg", 'r') ?: findSideBone(nodes, "thigh", 'r')
            leftLowerLeg = findSideBone(nodes, "lowerleg", 'l') ?: findSideBone(nodes, "calf", 'l')
            rightLowerLeg = findSideBone(nodes, "lowerleg", 'r') ?: findSideBone(nodes, "calf", 'r')
            baseTransform.set(scene.modelInstance.transform)
            modelHeight = height
            println(
                "[pet3d] nodes=${nodes.size} head=${head?.id} neck=${neck?.id} chest=${chest?.id} " +
                    "arms=${leftUpperArm?.id}/${rightUpperArm?.id}",
            )

            // 弹簧骨（头发/裙摆）：从 VRM 扩展里读链和物理参数
            VrmSpringBones.parse(file).forEach { specs ->
                buildSpringChain(specs)?.let { springChains += it }
            }
            println("[pet3d] spring chains=${springChains.size} joints=${springChains.sumOf { it.size }}")

            // 表情：只保留了计划内的 morph target，按 mesh 建立「表情 → 权重下标」映射
            fun collectExpressionParts(n: Node) {
                n.parts?.forEach { p ->
                    if (p is NodePartPlus) {
                        val morph = p.morphTargets
                        if (morph != null && morph.count > 0) {
                            val meshIndex = scene.modelInstance.model.meshes.indexOf(p.meshPart.mesh, true)
                            val map = expressionPlan.indexByMesh[meshIndex].orEmpty()
                            if (map.isNotEmpty()) expressionParts += ExpressionPart(p, map)
                        }
                    }
                }
                for (i in 0 until n.childCount) collectExpressionParts(n.getChild(i))
            }
            scene.modelInstance.nodes.forEach { collectExpressionParts(it) }
            println("[pet3d] expressions=${expressionPlan.expressions} parts=${expressionParts.size}")

            fbo = FrameBuffer(Pixmap.Format.RGBA8888, SIZE, SIZE, true)
            status.value = "运行中"
            fpsStartNanos = System.nanoTime()
            println("[pet3d] GL=${Gdx.gl.glGetString(GL20.GL_VERSION)} loaded, h=$height")
        }

        override fun render() {
            if (paused) {
                runCatching { Thread.sleep(100L) }
                return
            }
            val dt = Gdx.graphics.deltaTime.coerceIn(0f, 0.1f)
            elapsed += dt

            val lx = lookX
            val ly = lookY
            val st = FORCED_POSE ?: behavior
            val breath = MathUtils.sin(elapsed * 1.7f) * 0.018f
            val gait = elapsed * 9f

            var armSwing = 0f
            var legSwing = 0f
            var armDown = 62f
            var rootDrop = 0f
            var chestPitch = breath + ly * 0.05f
            var headYaw = lx * 22f
            var headPitch = -ly * 12f
            var thighForward = 0f
            var kneeBend = 0f

            when (st) {
                PetBehaviorState.WALK -> {
                    armSwing = MathUtils.sin(gait) * 26f
                    legSwing = MathUtils.sin(gait) * 28f
                    chestPitch += 2f
                }
                PetBehaviorState.SIT -> {
                    armDown = 38f
                    chestPitch = 6f
                    thighForward = -72f
                    kneeBend = 72f
                    rootDrop = -0.30f * modelHeight
                    headPitch = -ly * 6f
                }
                PetBehaviorState.DRAG -> {
                    armDown = 34f
                    legSwing = MathUtils.sin(elapsed * 4f) * 6f
                    chestPitch = 4f
                }
                PetBehaviorState.SLEEP -> {
                    armDown = 58f
                    headPitch = 16f
                    chestPitch = 5f
                }
                PetBehaviorState.HAPPY, PetBehaviorState.REMIND -> {
                    rootDrop = abs(MathUtils.sin(elapsed * 8f)) * 0.02f * modelHeight
                }
                PetBehaviorState.FOCUS -> chestPitch += 4f
                PetBehaviorState.THINKING -> {
                    headYaw = 12f + MathUtils.sin(elapsed * 1.2f) * 5f
                    headPitch = 8f
                }
                else -> Unit
            }

            scene.modelInstance.transform.set(baseTransform)
            if (rootDrop != 0f) scene.modelInstance.transform.translate(0f, rootDrop, 0f)

            applyHead(chest, yaw = 0f, pitch = chestPitch)
            applyHead(neck, yaw = headYaw * 0.35f, pitch = headPitch * 0.4f)
            applyHead(head, yaw = headYaw, pitch = headPitch)

            applyArmPose(leftUpperArm, swing = armSwing, down = -armDown)
            applyArmPose(rightUpperArm, swing = -armSwing, down = armDown)
            applyArmPose(leftLowerArm, swing = 0f, down = -12f)
            applyArmPose(rightLowerArm, swing = 0f, down = 12f)

            applyLegPose(leftUpperLeg, thighForward + legSwing)
            applyLegPose(rightUpperLeg, thighForward - legSwing)
            applyLegPose(leftLowerLeg, kneeBend)
            applyLegPose(rightLowerLeg, kneeBend)

            scene.modelInstance.calculateTransforms()
            updateSprings(dt)
            updateExpressions(dt)

            fbo.begin()
            Gdx.gl.glClearColor(0f, 0f, 0f, 0f)
            Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
            sceneManager.update(dt)
            sceneManager.render()
            val pixmap = Pixmap.createFromFrameBuffer(0, 0, SIZE, SIZE)
            fbo.end()

            val image = pixmap.toBufferedImage()
            applyOutline(image)
            frame = image.toComposeImageBitmap()
            if (!loggedFirstFrame && System.getProperty("yiqi.pet3d") == "1") {
                runCatching {
                    javax.imageio.ImageIO.write(
                        image,
                        "png",
                        File(System.getProperty("java.io.tmpdir"), "pet3d-first.png"),
                    )
                }
            }
            if (frameCounter++ % 6 == 0) {
                val src = pixmap.pixels
                PetHitMask.buildGrid(SIZE, SIZE) { x, y ->
                    val i = ((SIZE - 1 - y) * SIZE + x) * 4
                    (src.get(i + 3).toInt() and 0xFF) / 255f
                }
            }
            pixmap.dispose()

            if (!loggedFirstFrame) {
                loggedFirstFrame = true
                println("[pet3d] first frame ${SIZE}x${SIZE}")
            }

            frames++
            val now = System.nanoTime()
            if (now - fpsStartNanos >= 1_000_000_000L) {
                fps.value = frames
                if (System.getProperty("yiqi.pet3d") == "1") println("[pet3d] fps=$frames")
                frames = 0
                fpsStartNanos = now
            }
        }

        private fun applyWorldRot(bone: Bone?, rot: Matrix4) {
            val b = bone ?: return
            mParent.set(b.node.parent?.globalTransform ?: mParent.idt())
            mTmp.set(mParent).inv().mul(rot).mul(mParent)
            mTmp.getRotation(tmpQ2, true)
            b.node.rotation.set(tmpQ2).mul(b.base)
        }

        /** 头部/颈部/胸部：先左右（world Y）再俯仰（world X）。 */
        private fun applyHead(bone: Bone?, yaw: Float, pitch: Float) {
            if (bone == null) return
            if (yaw == 0f && pitch == 0f) {
                bone.node.rotation.set(bone.base)
                return
            }
            mRot.idt()
            if (yaw != 0f) mRot.mul(mTmp.setToRotation(Vector3.Y, yaw))
            if (pitch != 0f) mRot.mul(mTmp.setToRotation(Vector3.X, pitch))
            applyWorldRot(bone, mRot)
        }

        /** 手臂：先放下（world Z）再前后摆（world X）。 */
        private fun applyArmPose(bone: Bone?, swing: Float, down: Float) {
            if (bone == null) return
            mRot.idt()
            if (swing != 0f) mRot.mul(mTmp.setToRotation(Vector3.X, swing))
            if (down != 0f) mRot.mul(mTmp.setToRotation(Vector3.Z, down))
            applyWorldRot(bone, mRot)
        }

        /** 腿：绕 world X 前后摆 / 屈膝。 */
        private fun applyLegPose(bone: Bone?, swing: Float) {
            if (bone == null) return
            if (swing == 0f) {
                bone.node.rotation.set(bone.base)
                return
            }
            mRot.setToRotation(Vector3.X, swing)
            applyWorldRot(bone, mRot)
        }

        private fun findSideBone(nodes: List<Node>, keyword: String, side: Char): Bone? {
            val helper = listOf("roll", "twist", "aim", "tops", "helper", "target", "ik", "constraint", "leaf", "end")
            val candidates = nodes.filter {
                val id = (it.id ?: "").lowercase()
                id.contains(keyword) && helper.none { h -> id.contains(h) }
            }
            val preferred = candidates.filter { (it.id ?: "").lowercase().contains("bip") }
                .ifEmpty { candidates }
                .sortedBy { (it.id ?: "").length }
            val hit = preferred.firstOrNull {
                val id = (it.id ?: "").lowercase()
                if (side == 'l') {
                    id.contains("left") || id.contains("_l_") || id.startsWith("l_") || id.endsWith("_l")
                } else {
                    id.contains("right") || id.contains("_r_") || id.startsWith("r_") || id.endsWith("_r")
                }
            }
            return hit?.let { Bone(it, Quaternion(it.rotation)) }
        }

        private fun collectNodes(node: Node, out: MutableList<Node>) {
            out += node
            for (i in 0 until node.childCount) collectNodes(node.getChild(i), out)
        }

        private fun findBone(nodes: List<Node>, keyword: String): Bone? {
            val hit = nodes.firstOrNull { (it.id ?: "").lowercase().contains(keyword) } ?: return null
            return Bone(hit, Quaternion(hit.rotation))
        }

        /** 表情联动：行为 → 预设表情，权重平滑过渡；眨眼独立随机。 */
        private fun updateExpressions(dt: Float) {
            if (expressionParts.isEmpty()) return
            val st = FORCED_POSE ?: behavior
            val lerp = (dt * 10f).coerceIn(0f, 1f)

            // 眨眼：睡着时闭眼，否则随机眨
            if (FORCE_BLINK) {
                blinkValue = 1f
            } else if (st == PetBehaviorState.SLEEP) {
                blinkValue += (1f - blinkValue) * (dt * 6f).coerceIn(0f, 1f)
            } else {
                blinkClock += dt
                if (blinkT < 0f && blinkClock >= blinkNext) {
                    blinkT = 0f
                    blinkClock = 0f
                    blinkNext = 2.2f + MathUtils.random(2.8f)
                }
                if (blinkT >= 0f) {
                    blinkT += dt
                    blinkValue = when {
                        blinkT < 0.06f -> blinkT / 0.06f
                        blinkT < 0.12f -> 1f
                        blinkT < 0.22f -> 1f - (blinkT - 0.12f) / 0.10f
                        else -> {
                            blinkT = -1f
                            0f
                        }
                    }
                } else {
                    blinkValue += (0f - blinkValue) * lerp
                }
            }

            val desired = HashMap<String, Float>()
            desired["blink"] = blinkValue
            for ((name, target) in expressionTargets(st)) {
                desired[name] = maxOf(desired[name] ?: 0f, target)
            }

            for (name in desired.keys.toList()) {
                val cur = expressionWeights[name] ?: 0f
                expressionWeights[name] = cur + ((desired[name] ?: 0f) - cur) * lerp
            }
            for (name in expressionWeights.keys.toList()) {
                if (name in desired) continue
                val cur = expressionWeights[name] ?: 0f
                expressionWeights[name] = cur + (0f - cur) * lerp
            }

            for (ep in expressionParts) {
                val values = ep.part.morphTargets?.values ?: continue
                for ((name, idx) in ep.index) {
                    if (idx in values.indices) {
                        values[idx] = (expressionWeights[name] ?: 0f).coerceIn(0f, 1f)
                    }
                }
            }
        }

        private fun expressionTargets(st: PetBehaviorState): Map<String, Float> = when (st) {
            PetBehaviorState.HAPPY, PetBehaviorState.PET -> mapOf("happy" to 0.85f)
            PetBehaviorState.POKE -> mapOf("angry" to 0.45f)
            PetBehaviorState.REMIND, PetBehaviorState.SPEAKING -> mapOf("aa" to 0.5f, "happy" to 0.2f)
            PetBehaviorState.SLEEP -> mapOf("relaxed" to 0.9f)
            else -> emptyMap()
        }

        private fun buildSpringChain(specs: List<SpringJointSpec>): List<SpringJoint>? {
            val joints = ArrayList<SpringJoint>()
            for (spec in specs) {
                val node = scene.modelInstance.getNode(spec.nodeName, true) ?: continue
                val child = if (node.childCount > 0) node.getChild(0) else null
                val offset = child?.translation?.cpy() ?: Vector3(0f, -0.02f, 0f)
                val length = offset.len().coerceAtLeast(1e-4f)
                val base = Quaternion(node.rotation)
                joints += SpringJoint(
                    node = node,
                    base = base,
                    length = length,
                    restDirParent = Quaternion(base).transform(Vector3(offset).nor()),
                    stiffness = spec.stiffness,
                    drag = spec.dragForce,
                    gravity = Vector3(spec.gravityX, spec.gravityY, spec.gravityZ).nor(),
                    gravityPower = spec.gravityPower,
                )
            }
            if (joints.isEmpty()) return null

            scene.modelInstance.calculateTransforms()
            for (j in joints) {
                val pos = j.node.globalTransform.getTranslation(Vector3())
                val pq = j.node.parent?.globalTransform?.getRotation(Quaternion(), true) ?: Quaternion()
                val dir = Quaternion(pq).transform(Vector3(j.restDirParent))
                j.tail.set(pos).mulAdd(dir, j.length)
                j.prevTail.set(j.tail)
            }
            return joints
        }

        /** Verlet 弹簧链：每个关节模拟尾端位置，再把方向差转成骨骼旋转。 */
        private fun updateSprings(dt: Float) {
            if (springChains.isEmpty()) return
            val pos = Vector3()
            val pq = Quaternion()
            for (chain in springChains) {
                for (j in chain) {
                    j.node.globalTransform.getTranslation(pos)
                    j.node.parent?.globalTransform?.getRotation(pq, true)
                    val restTail = Vector3(pos).mulAdd(Quaternion(pq).transform(Vector3(j.restDirParent)), j.length)
                    val curDir = Vector3(j.tail).sub(pos).nor()

                    val next = Vector3(j.tail)
                    next.add(Vector3(j.tail).sub(j.prevTail).scl(1f - j.drag.coerceIn(0f, 0.95f)))
                    next.add(Vector3(restTail).sub(j.tail).scl(j.stiffness.coerceIn(0f, 1f) * 30f * dt))
                    next.mulAdd(j.gravity, j.gravityPower * 3f * dt)
                    next.x += -motionX * 0.0006f
                    if (next.dst(pos) > j.length * 3f) {
                        next.sub(pos).nor().scl(j.length * 3f).add(pos)
                    }

                    j.prevTail.set(j.tail)
                    j.tail.set(next)

                    val desired = Vector3(j.tail).sub(pos).nor()
                    if (desired.len2() < 1e-6f) continue
                    val q = Quaternion().setFromCross(curDir, desired)
                    val local = Quaternion(pq).conjugate().mul(q).mul(pq).mul(j.base)
                    j.node.rotation.set(local)
                }
            }
            scene.modelInstance.calculateTransforms()
        }

        private fun isVrm0(file: File): Boolean = runCatching {
            val head = file.inputStream().use { it.readNBytes(64 * 1024) }
            val text = String(head, Charsets.UTF_8)
            !text.contains("VRMC_vrm") && text.contains("\"VRM\"")
        }.getOrDefault(false)

        override fun dispose() {
            runCatching { sceneManager.dispose() }
            runCatching { asset.dispose() }
            runCatching { fbo.dispose() }
            status.value = "已停止"
        }
    }

    /** 描边：把不透明像素向外膨胀 [OUTLINE_WIDTH] 格，只在透明处落笔。 */
    internal fun applyOutline(image: BufferedImage) {
        val w = image.width
        val h = image.height
        val data = (image.raster.dataBuffer as DataBufferInt).data

        val solid = BooleanArray(w * h)
        for (i in data.indices) solid[i] = (data[i] ushr 24) > 48

        var mask = solid.copyOf()
        repeat(OUTLINE_WIDTH) {
            val next = mask.copyOf()
            for (y in 0 until h) {
                val row = y * w
                val y0 = if (y > 0) y - 1 else 0
                val y1 = if (y < h - 1) y + 1 else h - 1
                for (x in 0 until w) {
                    if (!mask[row + x]) continue
                    val x0 = if (x > 0) x - 1 else 0
                    val x1 = if (x < w - 1) x + 1 else w - 1
                    for (ny in y0..y1) {
                        val nrow = ny * w
                        for (nx in x0..x1) next[nrow + nx] = true
                    }
                }
            }
            mask = next
        }

        val rgb = OUTLINE_COLOR and 0x00FFFFFF
        val alpha = (OUTLINE_COLOR ushr 24) and 0xFF
        for (i in data.indices) {
            if (mask[i] && !solid[i]) data[i] = (alpha shl 24) or rgb
        }
    }

    /** Pixmap(RGBA, 原点在左下) → ARGB BufferedImage（上下翻转）。 */
    private fun Pixmap.toBufferedImage(): BufferedImage {        val w = width
        val h = height
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val dst = (image.raster.dataBuffer as DataBufferInt).data
        val src = pixels
        for (row in 0 until h) {
            val srcRow = h - 1 - row
            for (col in 0 until w) {
                val i = (srcRow * w + col) * 4
                val r = src.get(i).toInt() and 0xFF
                val g = src.get(i + 1).toInt() and 0xFF
                val b = src.get(i + 2).toInt() and 0xFF
                val a = src.get(i + 3).toInt() and 0xFF
                dst[row * w + col] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return image
    }
}
