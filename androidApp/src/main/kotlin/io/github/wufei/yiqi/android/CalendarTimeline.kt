package io.github.wufei.yiqi.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wufei.yiqi.db.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** 时间轴块：start/end 分钟 + 重叠簇内贪心分列（旧版 Timeline.geometry 的口径）。 */
data class TBlock(val t: Tasks, val s: Int, val e: Int, val lane: Int, val lanes: Int)

private fun minOfDay(millis: Long): Int {
    val t = Ui.local(millis)
    return t.hour * 60 + t.minute
}

fun layoutBlocks(tasks: List<Tasks>): List<TBlock> {
    val items = tasks.filter { it.due != null }.map { t ->
        val s = minOfDay(t.due!!)
        val e = (t.end?.let { minOfDay(it) } ?: (s + 30)).coerceAtLeast(s + 15)
        Triple(t, s, e)
    }.sortedBy { it.second }
    val out = mutableListOf<TBlock>()
    var i = 0
    while (i < items.size) {
        var j = i
        var clusterEnd = items[i].third
        while (j + 1 < items.size && items[j + 1].second < clusterEnd) {
            j++
            clusterEnd = maxOf(clusterEnd, items[j].third)
        }
        val cluster = items.subList(i, j + 1)
        val laneEnds = mutableListOf<Int>()
        val assigned = mutableListOf<Int>()
        for ((_, s, e) in cluster) {
            var lane = laneEnds.indexOfFirst { it <= s }
            if (lane == -1) { lane = laneEnds.size; laneEnds.add(e) } else laneEnds[lane] = e
            assigned.add(lane)
        }
        val lanes = laneEnds.size
        cluster.forEachIndexed { k, (t, s, e) -> out.add(TBlock(t, s, e, assigned[k], lanes)) }
        i = j + 1
    }
    return out
}

/** 单日时间轴：高度=时长、颜色=优先级；重叠分列；showTitles 时日视图写标题、周视图不写。 */
@Composable
fun DayTimeline(tasks: List<Tasks>, hourHeight: Dp, showTitles: Boolean, onEdit: (Long) -> Unit, modifier: Modifier = Modifier) {
    val blocks = remember(tasks) { layoutBlocks(tasks) }
    BoxWithConstraints(modifier.height(hourHeight * 24)) {
        val w = maxWidth
        if (showTitles) {
            Column(Modifier.fillMaxWidth()) {
                for (h in 0..23) {
                    Box(Modifier.fillMaxWidth().height(hourHeight)) {
                        HorizontalDivider(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                        Text("${h.toString().padStart(2, '0')}:00", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
                    }
                }
            }
        }
        blocks.forEach { b ->
            val bw = w / b.lanes
            Box(
                Modifier.offset(x = bw * b.lane, y = hourHeight * (b.s / 60f))
                    .width(bw).height(hourHeight * ((b.e - b.s) / 60f))
                    .padding(1.dp)
                    .background(Pal.priority(b.t.priority).copy(alpha = 0.34f), RoundedCornerShape(4.dp))
                    .clickable { onEdit(b.t._id) }
                    .padding(2.dp),
            ) {
                if (showTitles) Text(b.t.title, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** 周视图：7 列色块（不写标题），点块进详情。 */
@Composable
fun WeekView(weekStart: LocalDate, tasks: List<Tasks>, onEdit: (Long) -> Unit) {
    val days = remember(weekStart) { (0..6).map { weekStart.plus(DatePeriod(days = it)) } }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            days.forEach { d ->
                Text("${d.monthNumber}/${d.dayOfMonth}", fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
            }
        }
        Row(Modifier.fillMaxWidth().height(480.dp)) {
            days.forEach { d ->
                val dayTasks = tasks.filter { it.due != null && Ui.local(it.due!!).date == d }
                Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    DayTimeline(dayTasks, 20.dp, false, onEdit, Modifier.fillMaxWidth())
                }
            }
        }
        Text("点方块看任务详情 · 高度代表时长，颜色代表优先级", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(8.dp))
    }
}

/** 日视图：单列时间轴，块内写完整标题。 */
@Composable
fun DayView(day: LocalDate, tasks: List<Tasks>, onEdit: (Long) -> Unit) {
    val dayTasks = tasks.filter { it.due != null && Ui.local(it.due!!).date == day }
    val scroll = rememberScrollState()
    val pxPerMin = with(LocalDensity.current) { 48.dp.toPx() } / 60f
    LaunchedEffect(day, dayTasks) {
        val first = dayTasks.minOfOrNull { minOfDay(it.due!!) }
        scroll.scrollTo((((first ?: (9 * 60)) - 60).coerceAtLeast(0) * pxPerMin).toInt())
    }
    Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
        DayTimeline(dayTasks, 48.dp, true, onEdit, Modifier.fillMaxWidth())
    }
}