@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Project_templates
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.db.randomUuid
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 项目模板（Phase 5.4）：跨端一致且可序列化进 `project_templates.payload_json` 的模板模型与服务。
 * - 6 套内置轻量模板仅作为可选起点，绝不自动安装/强制使用；
 * - 模板只保存纯结构（标题、优先级、相对日期偏移、提醒偏移、多级子任务），
 *   绝不保存原始 `_id` / UUID / 完成态 / 已删记录；
 * - 从模板创建项目生成全新 UUID、全新主/子任务，可按相对日期还原排期并可选复制提醒。
 */
object ProjectTemplates {

    @Serializable
    data class TemplateSubItem(
        val title: String,
        val priority: Long = 0L,
        val sort: Long = 0L,
        val children: List<TemplateSubItem> = emptyList(),
    )

    @Serializable
    data class TemplateTaskItem(
        val title: String,
        val note: String = "",
        val priority: Long = 0L,
        val execStatus: Long = 0L,
        val dayOffset: Int? = null,
        val startHour: Int? = null,
        val startMinute: Int? = null,
        val durationMinutes: Int? = null,
        val reminderMinutes: List<Int> = emptyList(),
        val sort: Long = 0L,
        val subtasks: List<TemplateSubItem> = emptyList(),
    )

    @Serializable
    data class TemplatePayload(
        val version: Int = 1,
        val defaultView: String = ProjectMath.ProjectView.LIST,
        val targetDayOffset: Int? = null,
        val tasks: List<TemplateTaskItem> = emptyList(),
    )

    @Serializable
    data class BuiltInTemplate(
        val key: String,
        val title: String,
        val description: String,
        val color: Long,
        val icon: Long,
        val payload: TemplatePayload,
    )

    data class TemplateSummary(
        val template: Project_templates,
        val payload: TemplatePayload,
        val taskCount: Int,
        val subtaskCount: Int,
        val hasReminders: Boolean,
    )

    val BUILT_IN: List<BuiltInTemplate> = listOf(
        BuiltInTemplate(
            key = "software_dev",
            title = "软件开发",
            description = "从需求评审、核心研发到测试上线与复盘的标准迭代节奏",
            color = 0xFF4778E8L,
            icon = 1L,
            payload = TemplatePayload(
                defaultView = ProjectMath.ProjectView.KANBAN,
                targetDayOffset = 7,
                tasks = listOf(
                    TemplateTaskItem(
                        title = "需求评审",
                        note = "明确目标、范围与验收口径",
                        priority = 3L,
                        dayOffset = 1,
                        startHour = 10,
                        startMinute = 0,
                        durationMinutes = 60,
                        reminderMinutes = listOf(15),
                        sort = 1L,
                        subtasks = listOf(
                            TemplateSubItem(
                                title = "明确目标与范围",
                                priority = 2L,
                                sort = 1L,
                                children = listOf(
                                    TemplateSubItem("梳理用户故事", 2L, 1L),
                                    TemplateSubItem("确认验收标准", 2L, 2L),
                                ),
                            ),
                            TemplateSubItem("输出评审纪要与排期", 0L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "核心研发",
                        note = "按拆解任务推进实现与自测",
                        priority = 3L,
                        execStatus = ProjectMath.TaskExecStatus.IN_PROGRESS,
                        dayOffset = 3,
                        startHour = 14,
                        startMinute = 0,
                        durationMinutes = 240,
                        reminderMinutes = listOf(30),
                        sort = 2L,
                        subtasks = listOf(
                            TemplateSubItem(
                                title = "架构与数据模型",
                                priority = 2L,
                                sort = 1L,
                                children = listOf(
                                    TemplateSubItem("接口设计", 2L, 1L),
                                    TemplateSubItem("任务拆解", 0L, 2L),
                                ),
                            ),
                            TemplateSubItem(
                                title = "功能开发",
                                priority = 3L,
                                sort = 2L,
                                children = listOf(
                                    TemplateSubItem("核心逻辑", 3L, 1L),
                                    TemplateSubItem("边界处理", 2L, 2L),
                                ),
                            ),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "测试与回归",
                        note = "覆盖主流程与关键边界",
                        priority = 2L,
                        dayOffset = 5,
                        startHour = 10,
                        startMinute = 0,
                        durationMinutes = 120,
                        reminderMinutes = listOf(30),
                        sort = 3L,
                        subtasks = listOf(
                            TemplateSubItem("编写测试用例", 2L, 1L),
                            TemplateSubItem("执行回归与缺陷修复", 0L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "上线与复盘",
                        note = "发布检查、线上验证与复盘记录",
                        priority = 2L,
                        dayOffset = 7,
                        startHour = 15,
                        startMinute = 0,
                        durationMinutes = 90,
                        reminderMinutes = listOf(15),
                        sort = 4L,
                        subtasks = listOf(
                            TemplateSubItem("发布检查清单", 2L, 1L),
                            TemplateSubItem("线上验证", 0L, 2L),
                            TemplateSubItem("复盘记录", 0L, 3L),
                        ),
                    ),
                ),
            ),
        ),
        BuiltInTemplate(
            key = "client_delivery",
            title = "客户交付",
            description = "客户项目从需求确认、方案演示到回款归档的交付清单",
            color = 0xFF3FAE7AL,
            icon = 2L,
            payload = TemplatePayload(
                defaultView = ProjectMath.ProjectView.KANBAN,
                targetDayOffset = 14,
                tasks = listOf(
                    TemplateTaskItem(
                        title = "需求确认",
                        note = "与客户对齐范围与验收标准",
                        priority = 3L,
                        dayOffset = 1,
                        startHour = 10,
                        startMinute = 0,
                        durationMinutes = 60,
                        reminderMinutes = listOf(30),
                        sort = 1L,
                        subtasks = listOf(
                            TemplateSubItem("整理需求清单", 2L, 1L),
                            TemplateSubItem("客户签字确认", 2L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "等待客户确认",
                        note = "跟进客户反馈与修改意见",
                        priority = 3L,
                        execStatus = ProjectMath.TaskExecStatus.WAITING,
                        dayOffset = 4,
                        startHour = 11,
                        startMinute = 0,
                        durationMinutes = 30,
                        reminderMinutes = listOf(15),
                        sort = 2L,
                        subtasks = listOf(
                            TemplateSubItem("发送确认邮件", 0L, 1L),
                            TemplateSubItem("记录反馈问题", 2L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "方案演示",
                        note = "现场演示并收集反馈",
                        priority = 3L,
                        dayOffset = 8,
                        startHour = 14,
                        startMinute = 0,
                        durationMinutes = 90,
                        reminderMinutes = listOf(60, 15),
                        sort = 3L,
                        subtasks = listOf(
                            TemplateSubItem("准备演示环境", 2L, 1L),
                            TemplateSubItem("演示与答疑", 0L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "尾款与归档",
                        note = "确认验收、开票收款并归档资料",
                        priority = 2L,
                        dayOffset = 14,
                        startHour = 16,
                        startMinute = 0,
                        durationMinutes = 45,
                        reminderMinutes = listOf(1440),
                        sort = 4L,
                        subtasks = listOf(
                            TemplateSubItem("提交验收报告", 2L, 1L),
                            TemplateSubItem("跟进尾款", 2L, 2L),
                            TemplateSubItem("项目资料归档", 0L, 3L),
                        ),
                    ),
                ),
            ),
        ),
        BuiltInTemplate(
            key = "study_plan",
            title = "学习计划",
            description = "拆解大纲、保持每日练习并以阶段复盘持续推进",
            color = 0xFF9B51E0L,
            icon = 3L,
            payload = TemplatePayload(
                defaultView = ProjectMath.ProjectView.LIST,
                targetDayOffset = 21,
                tasks = listOf(
                    TemplateTaskItem(
                        title = "大纲拆解",
                        note = "明确学习目标与阶段范围",
                        priority = 3L,
                        dayOffset = 1,
                        startHour = 20,
                        startMinute = 0,
                        durationMinutes = 45,
                        reminderMinutes = listOf(15),
                        sort = 1L,
                        subtasks = listOf(
                            TemplateSubItem("收集学习资料", 2L, 1L),
                            TemplateSubItem("拆分阶段目标", 2L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "每日练习",
                        note = "每天固定时间完成练习并记录卡点",
                        priority = 2L,
                        dayOffset = 2,
                        startHour = 20,
                        startMinute = 30,
                        durationMinutes = 60,
                        reminderMinutes = listOf(15),
                        sort = 2L,
                        subtasks = listOf(
                            TemplateSubItem("完成今日练习", 2L, 1L),
                            TemplateSubItem("整理错题与疑问", 0L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "阶段复盘",
                        note = "总结掌握情况并调整下一步计划",
                        priority = 2L,
                        dayOffset = 21,
                        startHour = 20,
                        startMinute = 0,
                        durationMinutes = 60,
                        reminderMinutes = listOf(60),
                        sort = 3L,
                        subtasks = listOf(
                            TemplateSubItem("回顾阶段笔记", 0L, 1L),
                            TemplateSubItem("制定后续计划", 2L, 2L),
                        ),
                    ),
                ),
            ),
        ),
        BuiltInTemplate(
            key = "home_renovation",
            title = "家庭装修",
            description = "设计测量、隐蔽工程验收、主材采购与软装进场全流程",
            color = 0xFFF2994AL,
            icon = 4L,
            payload = TemplatePayload(
                defaultView = ProjectMath.ProjectView.LIST,
                targetDayOffset = 30,
                tasks = listOf(
                    TemplateTaskItem(
                        title = "设计测量",
                        note = "确认户型尺寸与设计需求",
                        priority = 3L,
                        dayOffset = 1,
                        startHour = 9,
                        startMinute = 30,
                        durationMinutes = 120,
                        reminderMinutes = listOf(60),
                        sort = 1L,
                        subtasks = listOf(
                            TemplateSubItem("现场量房", 2L, 1L),
                            TemplateSubItem("确认设计方案", 2L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "隐蔽工程验收",
                        note = "水电、防水验收留存照片",
                        priority = 3L,
                        dayOffset = 10,
                        startHour = 10,
                        startMinute = 0,
                        durationMinutes = 90,
                        reminderMinutes = listOf(60),
                        sort = 2L,
                        subtasks = listOf(
                            TemplateSubItem("水电验收", 3L, 1L),
                            TemplateSubItem("防水闭水试验", 2L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "主材采购",
                        note = "按预算确认瓷砖、地板与洁具",
                        priority = 2L,
                        dayOffset = 15,
                        startHour = 14,
                        startMinute = 0,
                        durationMinutes = 120,
                        reminderMinutes = listOf(30),
                        sort = 3L,
                        subtasks = listOf(
                            TemplateSubItem("确认采购清单", 2L, 1L),
                            TemplateSubItem("比对价格与交付周期", 0L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "软装进场",
                        note = "家具家电进场安装与最终验收",
                        priority = 2L,
                        dayOffset = 30,
                        startHour = 10,
                        startMinute = 0,
                        durationMinutes = 180,
                        reminderMinutes = listOf(1440),
                        sort = 4L,
                        subtasks = listOf(
                            TemplateSubItem("家具家电验收", 2L, 1L),
                            TemplateSubItem("软装布置", 0L, 2L),
                        ),
                    ),
                ),
            ),
        ),
        BuiltInTemplate(
            key = "travel_prep",
            title = "旅行准备",
            description = "从证件机票、酒店预订到行李清单的出行准备",
            color = 0xFF56CCF2L,
            icon = 5L,
            payload = TemplatePayload(
                defaultView = ProjectMath.ProjectView.LIST,
                targetDayOffset = 7,
                tasks = listOf(
                    TemplateTaskItem(
                        title = "证件机票",
                        note = "检查证件有效期并确认航班",
                        priority = 3L,
                        dayOffset = 1,
                        startHour = 9,
                        startMinute = 0,
                        durationMinutes = 45,
                        reminderMinutes = listOf(30),
                        sort = 1L,
                        subtasks = listOf(
                            TemplateSubItem("检查身份证/护照", 3L, 1L),
                            TemplateSubItem("预订机票并值机", 2L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "酒店预订",
                        note = "确认位置、入住时间与取消政策",
                        priority = 2L,
                        dayOffset = 2,
                        startHour = 20,
                        startMinute = 0,
                        durationMinutes = 30,
                        reminderMinutes = listOf(15),
                        sort = 2L,
                        subtasks = listOf(
                            TemplateSubItem("比对酒店位置与价格", 0L, 1L),
                            TemplateSubItem("保存预订确认单", 2L, 2L),
                        ),
                    ),
                    TemplateTaskItem(
                        title = "行李清单",
                        note = "出发前按清单整理行李",
                        priority = 2L,
                        dayOffset = 7,
                        startHour = 19,
                        startMinute = 0,
                        durationMinutes = 90,
                        reminderMinutes = listOf(60),
                        sort = 3L,
                        subtasks = listOf(
                            TemplateSubItem(
                                title = "随身物品",
                                priority = 2L,
                                sort = 1L,
                                children = listOf(
                                    TemplateSubItem("证件与钱包", 3L, 1L),
                                    TemplateSubItem("手机与充电器", 0L, 2L),
                                ),
                            ),
                            TemplateSubItem("换洗衣物", 0L, 2L),
                        ),
                    ),
                ),
            ),
        ),
        BuiltInTemplate(
            key = "blank",
            title = "空白项目",
            description = "不含任何任务，快速创建一个干净的项目",
            color = 0xFF8E8E93L,
            icon = 0L,
            payload = TemplatePayload(
                defaultView = ProjectMath.ProjectView.LIST,
                targetDayOffset = null,
                tasks = emptyList(),
            ),
        ),
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * 保存已有项目为自定义模板：
     * - 严格过滤已删除任务/子任务；
     * - 绝不复制完成态（DONE 归为 TODO），不复制 UUID / _id；
     * - 记录相对项目创建日期的 dayOffset、本地起止时分/时长与提醒偏移；
     * - 返回新模板行 ID，项目不存在/已删或标题为空返回 null。
     */
    fun saveProjectAsTemplate(
        db: Db,
        projectId: Long,
        title: String,
        description: String = "",
        nowMillis: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        uuid: String = randomUuid(),
    ): Long? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        val project = db.yiqi.projectsQueries.selectProjectById(projectId).executeAsOneOrNull()
            ?: return null
        if (project.deleted != 0L) return null
        val anchorDate = TaskTime.localDateOf(project.created, zone)
        val aliveTasks = db.yiqi.tasksQueries.selectTasksByProject(projectId).executeAsList()
            .filter { it.deleted == 0L }
            .sortedWith(compareBy<Tasks> { it.sort }.thenBy { it._id })

        val taskItems = ArrayList<TemplateTaskItem>(aliveTasks.size)
        for (task in aliveTasks) {
            val execStatus = if (task.done != 0L) {
                ProjectMath.TaskExecStatus.TODO
            } else {
                ProjectMath.TaskExecStatus.normalize(task.exec_status, 0L)
            }
            var dayOffset: Int? = null
            var startHour: Int? = null
            var startMinute: Int? = null
            var durationMinutes: Int? = null
            var reminderMinutes: List<Int> = emptyList()
            val due = task.due
            if (due != null) {
                val local = Instant.fromEpochMilliseconds(due).toLocalDateTime(zone)
                dayOffset = (local.date.toEpochDays() - anchorDate.toEpochDays()).toInt()
                startHour = local.hour
                startMinute = local.minute
                val end = task.end
                if (end != null && end > due) {
                    val minutes = ((end - due + 59_999L) / 60_000L).toInt()
                    if (minutes > 0) durationMinutes = minutes
                }
                reminderMinutes = Reminds.load(db, task._id)
            }
            taskItems += TemplateTaskItem(
                title = task.title,
                note = task.note,
                priority = task.priority,
                execStatus = execStatus,
                dayOffset = dayOffset,
                startHour = startHour,
                startMinute = startMinute,
                durationMinutes = durationMinutes,
                reminderMinutes = reminderMinutes,
                sort = task.sort,
                subtasks = extractAliveSubtaskTree(db.yiqi.subsQueries.selectForTask(task._id).executeAsList()),
            )
        }

        val targetDayOffset = parseYmdOrNull(project.target_date)?.let {
            (it.toEpochDays() - anchorDate.toEpochDays()).toInt()
        }
        val payload = TemplatePayload(
            version = 1,
            defaultView = ProjectMath.ProjectView.normalize(project.default_view),
            targetDayOffset = targetDayOffset,
            tasks = taskItems,
        )
        var templateId: Long? = null
        db.yiqi.transaction {
            db.yiqi.project_templatesQueries.insertProjectTemplate(
                title = cleanTitle,
                description = description.trim(),
                color = project.color,
                icon = project.icon,
                payload_json = encodePayload(payload),
                created = nowMillis,
                uuid = uuid,
                updated_at = nowMillis,
            )
            templateId = db.yiqi.project_templatesQueries.selectProjectTemplateIdByUuid(uuid).executeAsOneOrNull()
        }
        return templateId
    }

    /**
     * 从模板创建项目（单事务）：
     * - 项目、主任务、子任务全部生成全新 UUID v4，完成态清零；
     * - 仅当 `dayOffset != null` 才按 [anchorDate] + 相对天数还原排期，否则保持待规划；
     * - 仅当 `copyReminders == true && due != null && reminderMinutes 非空` 才写入提醒，
     *   否则一条提醒也不写入（不自动补默认 [0] 提醒）；
     * - 多级子任务迭代写入并重映射 parent_id，保留优先级与 sort。
     */
    fun createProjectFromTemplate(
        db: Db,
        payload: TemplatePayload,
        title: String,
        description: String = "",
        color: Long,
        icon: Long = 0L,
        defaultView: String = payload.defaultView,
        anchorDate: LocalDate,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        copyReminders: Boolean = true,
        nowMillis: Long,
        targetDate: Long? = null,
    ): Long? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        val normalizedView = ProjectMath.ProjectView.normalize(defaultView)
        val resolvedTargetDate = targetDate
            ?: payload.targetDayOffset?.let { offset ->
                ymdOf(anchorDate.plus(DatePeriod(days = offset)))
            }
        var newProjectId = -1L
        db.yiqi.transaction {
            val projectSort = (db.yiqi.projectsQueries.maxProjectSort().executeAsOneOrNull()?.MAX ?: 0L) + 1L
            val projectUuid = randomUuid()
            db.yiqi.projectsQueries.insertProject(
                title = cleanTitle,
                description = description.trim(),
                color = color,
                icon = icon,
                target_date = resolvedTargetDate,
                status = ProjectMath.ProjectStatus.ACTIVE,
                pin = 0L,
                sort = projectSort,
                created = nowMillis,
                uuid = projectUuid,
                updated_at = nowMillis,
            )
            newProjectId = db.yiqi.projectsQueries.selectProjectIdByUuid(projectUuid).executeAsOne()
            if (normalizedView != ProjectMath.ProjectView.LIST) {
                db.yiqi.projectsQueries.setProjectDefaultView(normalizedView, nowMillis, newProjectId)
            }
            for ((index, item) in payload.tasks.withIndex()) {
                val cleanTaskTitle = item.title.trim()
                if (cleanTaskTitle.isEmpty()) continue
                val taskSort = if (item.sort > 0L) item.sort else (index + 1L)
                val due: Long?
                val end: Long?
                if (item.dayOffset != null) {
                    val date = anchorDate.plus(DatePeriod(days = item.dayOffset))
                    val hour = item.startHour ?: 9
                    val minute = item.startMinute ?: 0
                    due = date.atTime(hour, minute).toInstant(zone).toEpochMilliseconds()
                    end = item.durationMinutes?.takeIf { it > 0 }?.let { due + it * 60_000L }
                } else {
                    due = null
                    end = null
                }
                val taskUuid = randomUuid()
                db.yiqi.tasksQueries.insertProjectTask(
                    title = cleanTaskTitle,
                    note = item.note,
                    priority = item.priority,
                    created = nowMillis,
                    due = due,
                    end = end,
                    project_id = newProjectId,
                    sort = taskSort,
                    uuid = taskUuid,
                    updated_at = nowMillis,
                )
                val taskId = db.yiqi.tasksQueries.selectTaskIdByUuid(taskUuid).executeAsOne()
                val execStatus = if (item.execStatus in ProjectMath.TaskExecStatus.TODO..ProjectMath.TaskExecStatus.WAITING) {
                    item.execStatus
                } else {
                    ProjectMath.TaskExecStatus.TODO
                }
                if (execStatus != ProjectMath.TaskExecStatus.TODO) {
                    db.yiqi.tasksQueries.setTaskExecStatus(
                        exec_status = execStatus,
                        done = 0L,
                        completed = null,
                        updated_at = nowMillis,
                        _id = taskId,
                    )
                }
                if (copyReminders && due != null && item.reminderMinutes.isNotEmpty()) {
                    for (minutes in item.reminderMinutes.distinct().sorted()) {
                        db.yiqi.remindersQueries.insertReminderFull(
                            task = taskId,
                            minutes = minutes.toLong(),
                            snooze = null,
                            deleted = 0L,
                            uuid = randomUuid(),
                            updated_at = nowMillis,
                        )
                    }
                }
                insertTemplateSubtasks(db, taskId, item.subtasks, nowMillis)
            }
        }
        return newProjectId
    }

    fun createProjectFromTemplate(
        db: Db,
        template: BuiltInTemplate,
        title: String = template.title,
        description: String = template.description,
        color: Long = template.color,
        icon: Long = template.icon,
        defaultView: String = template.payload.defaultView,
        anchorDate: LocalDate,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        copyReminders: Boolean = true,
        nowMillis: Long,
        targetDate: Long? = null,
    ): Long? = createProjectFromTemplate(
        db = db,
        payload = template.payload,
        title = title,
        description = description,
        color = color,
        icon = icon,
        defaultView = defaultView,
        anchorDate = anchorDate,
        zone = zone,
        copyReminders = copyReminders,
        nowMillis = nowMillis,
        targetDate = targetDate,
    )

    fun createProjectFromTemplate(
        db: Db,
        template: Project_templates,
        title: String = template.title,
        description: String = template.description,
        color: Long = template.color,
        icon: Long = template.icon,
        defaultView: String = parsePayload(template.payload_json).defaultView,
        anchorDate: LocalDate,
        zone: TimeZone = TimeZone.currentSystemDefault(),
        copyReminders: Boolean = true,
        nowMillis: Long,
        targetDate: Long? = null,
    ): Long? = createProjectFromTemplate(
        db = db,
        payload = parsePayload(template.payload_json),
        title = title,
        description = description,
        color = color,
        icon = icon,
        defaultView = defaultView,
        anchorDate = anchorDate,
        zone = zone,
        copyReminders = copyReminders,
        nowMillis = nowMillis,
        targetDate = targetDate,
    )

    /** 列出用户保存的未删除模板摘要（按创建时间倒序）。 */
    fun listUserTemplates(db: Db): List<TemplateSummary> =
        db.yiqi.project_templatesQueries.selectAliveProjectTemplates().executeAsList().map { row ->
            val payload = parsePayload(row.payload_json)
            var subtaskCount = 0
            var hasReminders = false
            for (task in payload.tasks) {
                if (task.reminderMinutes.isNotEmpty()) hasReminders = true
                subtaskCount += countSubtasks(task.subtasks)
            }
            TemplateSummary(
                template = row,
                payload = payload,
                taskCount = payload.tasks.size,
                subtaskCount = subtaskCount,
                hasReminders = hasReminders,
            )
        }

    fun deleteUserTemplate(db: Db, templateId: Long, nowMillis: Long): Boolean {
        val row = db.yiqi.project_templatesQueries.selectProjectTemplateById(templateId).executeAsOneOrNull()
            ?: return false
        if (row.deleted != 0L) return false
        db.yiqi.project_templatesQueries.softDeleteProjectTemplate(nowMillis, nowMillis, templateId)
        return true
    }

    fun restoreUserTemplate(db: Db, templateId: Long, nowMillis: Long): Boolean {
        val row = db.yiqi.project_templatesQueries.selectProjectTemplateById(templateId).executeAsOneOrNull()
            ?: return false
        if (row.deleted == 0L) return true
        db.yiqi.project_templatesQueries.restoreProjectTemplate(nowMillis, templateId)
        return true
    }

    /** 手写迭代式 JSON 序列化：深树不会因递归 toString 引发栈溢出。 */
    fun encodePayload(payload: TemplatePayload): String {
        val sb = StringBuilder()
        sb.append("{\"version\":").append(payload.version)
        sb.append(",\"defaultView\":").append(jsonString(payload.defaultView))
        sb.append(",\"targetDayOffset\":")
        if (payload.targetDayOffset == null) sb.append("null") else sb.append(payload.targetDayOffset)
        sb.append(",\"tasks\":[")
        payload.tasks.forEachIndexed { index, task ->
            if (index > 0) sb.append(',')
            sb.append("{\"title\":").append(jsonString(task.title))
            sb.append(",\"note\":").append(jsonString(task.note))
            sb.append(",\"priority\":").append(task.priority)
            sb.append(",\"execStatus\":").append(task.execStatus)
            sb.append(",\"dayOffset\":")
            if (task.dayOffset == null) sb.append("null") else sb.append(task.dayOffset)
            sb.append(",\"startHour\":")
            if (task.startHour == null) sb.append("null") else sb.append(task.startHour)
            sb.append(",\"startMinute\":")
            if (task.startMinute == null) sb.append("null") else sb.append(task.startMinute)
            sb.append(",\"durationMinutes\":")
            if (task.durationMinutes == null) sb.append("null") else sb.append(task.durationMinutes)
            sb.append(",\"reminderMinutes\":[")
            task.reminderMinutes.forEachIndexed { i, m ->
                if (i > 0) sb.append(',')
                sb.append(m)
            }
            sb.append("],\"sort\":").append(task.sort)
            sb.append(",\"subtasks\":")
            appendSubtaskJson(sb, task.subtasks)
            sb.append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    /** 解析 payload_json；空串/损坏 JSON 安全返回默认空模板，新字段缺省兼容旧模板（迭代式解析，深树安全）。 */
    fun parsePayload(raw: String): TemplatePayload {
        if (raw.isBlank()) return TemplatePayload()
        return runCatching {
            val root = parseJsonValue(raw) as? Map<*, *> ?: return@runCatching TemplatePayload()
            val tasks = (root["tasks"] as? List<*>)?.mapNotNull { element ->
                val task = element as? Map<*, *> ?: return@mapNotNull null
                val reminders = ((task["reminderMinutes"] ?: task["reminder_minutes"]) as? List<*>)
                    ?.mapNotNull { asInt(it) }.orEmpty()
                TemplateTaskItem(
                    title = task["title"] as? String ?: "",
                    note = task["note"] as? String ?: "",
                    priority = asLong(task["priority"]) ?: 0L,
                    execStatus = asLong(task["execStatus"]) ?: asLong(task["exec_status"]) ?: 0L,
                    dayOffset = asInt(task["dayOffset"]) ?: asInt(task["day_offset"]),
                    startHour = asInt(task["startHour"]) ?: asInt(task["start_hour"]),
                    startMinute = asInt(task["startMinute"]) ?: asInt(task["start_minute"]),
                    durationMinutes = asInt(task["durationMinutes"]) ?: asInt(task["duration_minutes"]),
                    reminderMinutes = reminders,
                    sort = asLong(task["sort"]) ?: 0L,
                    subtasks = parseSubtasksFromAny(task["subtasks"]),
                )
            }.orEmpty()
            TemplatePayload(
                version = asInt(root["version"]) ?: 1,
                defaultView = ProjectMath.ProjectView.normalize(
                    (root["defaultView"] as? String) ?: (root["default_view"] as? String),
                ),
                targetDayOffset = asInt(root["targetDayOffset"]) ?: asInt(root["target_day_offset"]),
                tasks = tasks,
            )
        }.getOrElse { TemplatePayload() }
    }

    // ------------------------------------------------------------------
    // 内部实现：深树迭代处理、序列化与日期工具
    // ------------------------------------------------------------------

    private fun extractAliveSubtaskTree(rawSubs: List<Subs>): List<TemplateSubItem> {
        val alive = rawSubs.filter { it.deleted == 0L }
            .sortedWith(compareBy<Subs> { it.sort }.thenBy { it._id })
        if (alive.isEmpty()) return emptyList()
        val byId = alive.associateBy { it._id }
        val rawParent = HashMap<Long, Long?>(alive.size)
        for (sub in alive) {
            rawParent[sub._id] = sub.parent_id?.takeIf { it != sub._id && byId.containsKey(it) }
        }
        // 迭代检测并打断环，避免深树/环导致无限循环或栈溢出
        val state = HashMap<Long, Int>(alive.size)
        for (sub in alive) {
            val startId = sub._id
            if (state[startId] == 2) continue
            val path = ArrayList<Long>()
            var current: Long? = startId
            while (current != null && state[current] != 2) {
                if (state[current] == 1) {
                    val cycleStart = path.indexOf(current)
                    if (cycleStart >= 0) {
                        for (i in cycleStart until path.size) rawParent[path[i]] = null
                    }
                    break
                }
                state[current] = 1
                path += current
                current = rawParent[current]
            }
            for (id in path) state[id] = 2
        }

        val childrenByParent = LinkedHashMap<Long?, MutableList<Long>>()
        for (sub in alive) {
            childrenByParent.getOrPut(rawParent[sub._id]) { ArrayList() }.add(sub._id)
        }
        val rootIds = childrenByParent[null].orEmpty()
        if (rootIds.isEmpty()) return emptyList()

        val orderedIds = ArrayList<Long>(alive.size)
        val childIndices = ArrayList<MutableList<Int>>(alive.size)
        val rootIndices = ArrayList<Int>(rootIds.size)
        val stack = ArrayDeque<Pair<Long, Int?>>()
        for (i in rootIds.indices.reversed()) stack.addLast(rootIds[i] to null)
        while (stack.isNotEmpty()) {
            val (id, parentIdx) = stack.removeLast()
            val idx = orderedIds.size
            orderedIds += id
            childIndices.add(ArrayList())
            if (parentIdx == null) rootIndices += idx else childIndices[parentIdx].add(idx)
            val kids = childrenByParent[id].orEmpty()
            for (i in kids.indices.reversed()) stack.addLast(kids[i] to idx)
        }
        val built = arrayOfNulls<TemplateSubItem>(orderedIds.size)
        for (i in orderedIds.indices.reversed()) {
            val source = byId[orderedIds[i]]!!
            val children = childIndices[i].map { built[it]!! }
            built[i] = TemplateSubItem(
                title = source.title,
                priority = source.priority,
                sort = source.sort,
                children = children,
            )
        }
        return rootIndices.map { built[it]!! }
    }

    private fun insertTemplateSubtasks(
        db: Db,
        taskId: Long,
        roots: List<TemplateSubItem>,
        nowMillis: Long,
    ) {
        if (roots.isEmpty()) return
        val stack = ArrayDeque<Pair<TemplateSubItem, Long?>>()
        for (i in roots.indices.reversed()) stack.addLast(roots[i] to null)
        while (stack.isNotEmpty()) {
            val (item, parentId) = stack.removeLast()
            val uuid = randomUuid()
            db.yiqi.subsQueries.insertSubTree(
                task = taskId,
                parent_id = parentId,
                title = item.title,
                done = 0L,
                priority = item.priority,
                sort = item.sort,
                deleted = 0L,
                uuid = uuid,
                updated_at = nowMillis,
            )
            val newSubId = db.yiqi.subsQueries.selectSubIdByUuid(uuid).executeAsOne()
            for (i in item.children.indices.reversed()) {
                stack.addLast(item.children[i] to newSubId)
            }
        }
    }

    private class SubWriteFrame(val item: TemplateSubItem) {
        var nextChild: Int = 0
    }

    private fun appendSubtaskJson(sb: StringBuilder, roots: List<TemplateSubItem>) {
        if (roots.isEmpty()) {
            sb.append("[]")
            return
        }
        sb.append('[')
        val frames = ArrayDeque<SubWriteFrame>()
        roots.forEachIndexed { rootIdx, root ->
            if (rootIdx > 0) sb.append(',')
            appendSubtaskOpen(sb, root)
            frames.addLast(SubWriteFrame(root))
            while (frames.isNotEmpty()) {
                val top = frames.last()
                val children = top.item.children
                if (top.nextChild < children.size) {
                    val child = children[top.nextChild++]
                    if (top.nextChild > 1) sb.append(',')
                    appendSubtaskOpen(sb, child)
                    frames.addLast(SubWriteFrame(child))
                } else {
                    sb.append("]}")
                    frames.removeLast()
                }
            }
        }
        sb.append(']')
    }

    private fun appendSubtaskOpen(sb: StringBuilder, item: TemplateSubItem) {
        sb.append("{\"title\":").append(jsonString(item.title))
        sb.append(",\"priority\":").append(item.priority)
        sb.append(",\"sort\":").append(item.sort)
        sb.append(",\"children\":[")
    }

    private fun parseSubtasksFromAny(element: Any?): List<TemplateSubItem> {
        val roots = element as? List<*> ?: return emptyList()
        if (roots.isEmpty()) return emptyList()
        val flat = ArrayList<Map<*, *>>()
        val childIndices = ArrayList<MutableList<Int>>()
        val rootIndices = ArrayList<Int>()
        val stack = ArrayDeque<Pair<Any?, Int?>>()
        for (i in roots.indices.reversed()) stack.addLast(roots[i] to null)
        while (stack.isNotEmpty()) {
            val (el, parentIdx) = stack.removeLast()
            val obj = el as? Map<*, *> ?: continue
            val idx = flat.size
            flat += obj
            childIndices.add(ArrayList())
            if (parentIdx == null) rootIndices += idx else childIndices[parentIdx].add(idx)
            val children = obj["children"] as? List<*> ?: continue
            for (i in children.indices.reversed()) stack.addLast(children[i] to idx)
        }
        val built = arrayOfNulls<TemplateSubItem>(flat.size)
        for (i in flat.indices.reversed()) {
            val obj = flat[i]
            built[i] = TemplateSubItem(
                title = obj["title"] as? String ?: "",
                priority = asLong(obj["priority"]) ?: 0L,
                sort = asLong(obj["sort"]) ?: 0L,
                children = childIndices[i].map { built[it]!! },
            )
        }
        return rootIndices.map { built[it]!! }
    }

    private fun jsonString(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c.code < 0x20) {
                    sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private class JsonFrame(
        val map: MutableMap<String, Any?>?,
        val list: MutableList<Any?>?,
    ) {
        var pendingKey: String? = null
        var expectKey: Boolean = map != null
    }

    /** 迭代式 JSON 解析器（支持对象/数组/字符串/数字/布尔/null），避免深嵌套递归爆栈。 */
    private fun parseJsonValue(text: String): Any? {
        val len = text.length
        var pos = 0

        fun skipWs() {
            while (pos < len && text[pos].isWhitespace()) pos++
        }

        fun parseStringLit(): String {
            pos++ // opening quote
            val sb = StringBuilder()
            while (pos < len) {
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= len) error("unterminated escape")
                        when (val e = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > len) error("bad unicode escape")
                                val hex = text.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            error("unterminated string")
        }

        fun parseScalarToken(): Any? {
            val c = text[pos]
            if (c == '"') return parseStringLit()
            if (text.startsWith("true", pos)) {
                pos += 4
                return true
            }
            if (text.startsWith("false", pos)) {
                pos += 5
                return false
            }
            if (text.startsWith("null", pos)) {
                pos += 4
                return null
            }
            val start = pos
            while (pos < len) {
                val ch = text[pos]
                if (ch == '-' || ch == '+' || ch == '.' || ch == 'e' || ch == 'E' || ch.isDigit()) pos++ else break
            }
            if (pos == start) error("unexpected char at $pos")
            val token = text.substring(start, pos)
            return if (token.contains('.') || token.contains('e', ignoreCase = true)) {
                token.toDouble()
            } else {
                token.toLongOrNull() ?: token.toDouble()
            }
        }

        val stack = ArrayDeque<JsonFrame>()
        var root: Any? = null
        fun attach(value: Any?, frame: JsonFrame?) {
            if (frame == null) {
                root = value
                return
            }
            if (frame.map != null) {
                val key = frame.pendingKey ?: return
                frame.map[key] = value
                frame.pendingKey = null
                frame.expectKey = false
            } else {
                frame.list!!.add(value)
            }
        }

        while (true) {
            skipWs()
            if (pos >= len) break
            val ch = text[pos]
            val top = stack.lastOrNull()
            when (ch) {
                '{' -> {
                    pos++
                    val m = LinkedHashMap<String, Any?>()
                    attach(m, top)
                    stack.addLast(JsonFrame(m, null))
                }
                '[' -> {
                    pos++
                    val a = ArrayList<Any?>()
                    attach(a, top)
                    stack.addLast(JsonFrame(null, a))
                }
                '}', ']' -> {
                    pos++
                    if (stack.isNotEmpty()) stack.removeLast()
                }
                ',' -> {
                    pos++
                    if (top?.map != null) top.expectKey = true
                }
                ':' -> pos++
                '"' -> {
                    if (top != null && top.map != null && top.expectKey) {
                        top.pendingKey = parseStringLit()
                        top.expectKey = false
                    } else {
                        val s = parseStringLit()
                        attach(s, top)
                    }
                }
                else -> {
                    val v = parseScalarToken()
                    attach(v, top)
                }
            }
        }
        return root
    }

    private fun asLong(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Number -> value.toLong()
        is String -> value.toLongOrNull()
        else -> null
    }

    private fun asInt(value: Any?): Int? = asLong(value)?.toInt()

    private fun countSubtasks(roots: List<TemplateSubItem>): Int {
        var count = 0
        val stack = ArrayDeque<TemplateSubItem>()
        roots.forEach { stack.addLast(it) }
        while (stack.isNotEmpty()) {
            val item = stack.removeLast()
            count++
            item.children.forEach { stack.addLast(it) }
        }
        return count
    }

    private fun ymdOf(date: LocalDate): Long =
        date.year * 10000L + date.monthNumber * 100L + date.dayOfMonth

    private fun parseYmdOrNull(raw: Long?): LocalDate? {
        if (raw == null || raw <= 0L) return null
        val year = (raw / 10000L).toInt()
        val month = ((raw % 10000L) / 100L).toInt()
        val day = (raw % 100L).toInt()
        return runCatching { LocalDate(year, month, day) }.getOrNull()
    }

}
