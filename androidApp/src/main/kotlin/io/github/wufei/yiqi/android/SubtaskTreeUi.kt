package io.github.wufei.yiqi.android

import io.github.wufei.yiqi.db.Subs

internal data class FlatSubNode(
    val sub: Subs,
    val depth: Int,
    val hasChildren: Boolean,
    val siblingIndex: Int,
    val siblingCount: Int,
)

/**
 * 纯迭代防环 DFS 扁平化多级子任务树（绝不递归，杜绝深树栈溢出与脏数据环死循环）。
 */
internal fun flattenSubtaskTree(subs: List<Subs>): List<FlatSubNode> {
    if (subs.isEmpty()) return emptyList()
    val byId = subs.associateBy { it._id }
    val childrenByParent = HashMap<Long?, MutableList<Subs>>()
    for (s in subs) {
        val validParent = s.parent_id?.takeIf { it != s._id && it in byId }
        childrenByParent.getOrPut(validParent) { ArrayList() }.add(s)
    }
    for (list in childrenByParent.values) {
        list.sortWith(compareBy<Subs> { it.sort }.thenBy { it._id })
    }

    data class Frame(val sub: Subs, val depth: Int, val sibIdx: Int, val sibCount: Int)

    val out = ArrayList<FlatSubNode>(subs.size)
    val visited = HashSet<Long>(subs.size)
    val stack = ArrayDeque<Frame>()

    val roots = childrenByParent[null].orEmpty()
    for (i in roots.indices.reversed()) {
        stack.addLast(Frame(roots[i], 0, i, roots.size))
    }

    while (stack.isNotEmpty()) {
        val f = stack.removeLast()
        if (!visited.add(f.sub._id)) continue
        val children = childrenByParent[f.sub._id].orEmpty()
        out.add(FlatSubNode(f.sub, f.depth, children.isNotEmpty(), f.sibIdx, f.sibCount))
        for (i in children.indices.reversed()) {
            if (children[i]._id !in visited) {
                stack.addLast(Frame(children[i], f.depth + 1, i, children.size))
            }
        }
    }

    // 若存在环路导致的未访问节点，按原顺序追加兜底，绝不丢项
    if (visited.size < subs.size) {
        val extras = subs.filter { it._id !in visited }.sortedWith(compareBy<Subs> { it.sort }.thenBy { it._id })
        for (s in extras) {
            out.add(FlatSubNode(s, 0, false, 0, 1))
        }
    }
    return out
}
