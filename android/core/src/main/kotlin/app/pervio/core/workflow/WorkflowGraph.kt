package app.pervio.core.workflow

import app.pervio.core.sessions.AgentBackend

/** One step as the flow diagram draws it: from a running workflow's ledger, an editor's draft, or a template. */
data class GraphNode(
    val id: String,
    val backend: AgentBackend,
    /** "" for a step that is not running anywhere (a draft, a template); else pending, running, done, failed, skipped. */
    val status: String,
    /** What it waits for: which row it sits in. */
    val dependsOn: List<String>,
    /** Whose output it takes in: the lines drawn to it. */
    val inputs: List<String> = dependsOn,
    val isCommand: Boolean = false,
)

/**
 * Where a workflow's steps sit in its flow diagram — the iOS app's own layout
 * (WorkflowGraphView.swift): rows from the top down, a step one row below the
 * lowest thing it waits for, steps that wait for nothing in common side by
 * side in the order they were written. A LINE is data, not order: it runs
 * from a step to each step that takes its output in.
 */
object WorkflowGraph {
    const val NODE_W = 108f
    const val NODE_H = 54f
    const val H_GAP = 14f
    const val V_GAP = 42f
    const val PAD = 14f
    /** A node's footprint: its card and the card's own padding. */
    const val CELL_W = NODE_W + 18f
    const val CELL_H = NODE_H + 14f

    data class Point(val x: Float, val y: Float)
    data class Edge(val from: Point, val to: Point, /** The step it leaves has finished: the line is drawn as travelled. */ val done: Boolean)
    data class Layout(val centers: Map<String, Point>, val edges: List<Edge>, val width: Float, val height: Float)

    fun layout(nodes: List<GraphNode>): Layout {
        if (nodes.isEmpty()) return Layout(emptyMap(), emptyList(), 0f, 0f)
        val ids = nodes.map { it.id }.toSet()
        val byId = HashMap<String, GraphNode>().apply { for (n in nodes) putIfAbsent(n.id, n) }
        val order = HashMap<String, Int>().apply { nodes.forEachIndexed { i, n -> putIfAbsent(n.id, i) } }

        // The longest way down to it. A step that waits for itself in a ring is put at the top, so nothing goes round for ever.
        val memo = HashMap<String, Int>()
        val visiting = HashSet<String>()
        fun layer(id: String): Int {
            memo[id]?.let { return it }
            if (!visiting.add(id)) return 0
            val deps = byId[id]?.dependsOn.orEmpty().filter { it in ids && it != id }
            val l = if (deps.isEmpty()) 0 else 1 + deps.maxOf { layer(it) }
            visiting.remove(id)
            memo[id] = l
            return l
        }
        for (n in nodes) layer(n.id)

        val maxLayer = memo.values.max()
        val rows = List(maxLayer + 1) { ArrayList<String>() }
        for (n in nodes) if (n.id !in rows[memo.getValue(n.id)]) rows[memo.getValue(n.id)] += n.id
        rows.forEach { row -> row.sortBy { order[it] ?: 0 } }

        val widest = rows.maxOf { it.size }
        val width = widest * CELL_W + maxOf(0, widest - 1) * H_GAP + PAD * 2
        val height = (maxLayer + 1) * CELL_H + maxLayer * V_GAP + PAD * 2
        val centers = HashMap<String, Point>()
        rows.forEachIndexed { l, row ->
            val rowW = row.size * CELL_W + maxOf(0, row.size - 1) * H_GAP
            val startX = (width - rowW) / 2
            val y = PAD + l * (CELL_H + V_GAP) + CELL_H / 2
            row.forEachIndexed { i, id -> centers[id] = Point(startX + i * (CELL_W + H_GAP) + CELL_W / 2, y) }
        }

        val edges = ArrayList<Edge>()
        for (n in nodes) {
            val to = centers[n.id] ?: continue
            for (dep in n.inputs) {
                if (dep !in ids || dep == n.id) continue
                val from = centers[dep] ?: continue
                edges += Edge(Point(from.x, from.y + CELL_H / 2 - 7), Point(to.x, to.y - CELL_H / 2 + 7), byId[dep]?.status == "done")
            }
        }
        return Layout(centers, edges, width, height)
    }

    private val REF = Regex("\\{\\{\\s*([A-Za-z0-9_-]+)\\.output\\s*\\}\\}")

    /** The steps whose output [text] takes in (`{{id.output}}`), each once, in the order they are first named. */
    fun outputRefs(text: String): List<String> = REF.findAll(text).map { it.groupValues[1] }.distinct().toList()
}
