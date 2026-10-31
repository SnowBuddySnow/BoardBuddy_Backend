package com.boardbuddy.boardbuddyserver.event.application

import kotlin.random.Random

/** Capacitated matching with crew quotas. Residual paths can relocate earlier unlocked choices. */
internal object GroupizeAllocator {
    data class Applicant(val userId: Long, val crewId: Long?, val allowedChildren: List<Long>)
    data class Child(val id: Long, val capacity: Int?, val crewLimit: Int?, val externalUsers: Set<Long>)

    fun allocate(applicants: List<Applicant>, children: List<Child>, locked: List<GroupizeService.Placement>,
                 crewIds: Map<Long, Long?>, random: Random): List<GroupizeService.Placement> {
        require(applicants.size + locked.size <= 5000) { "An allocation supports at most 5000 members" }
        if (applicants.isEmpty()) return locked
        val users = applicants.shuffled(random)
        val childIndex = children.mapIndexed { index, child -> child.id to index }.toMap()
        val baseUsers = children.map { child -> child.externalUsers + locked.filter { it.childEventId == child.id }.map { it.userId } }
        val baseCrews = baseUsers.map { members -> members.mapNotNull { crewIds[it] }.groupingBy { it }.eachCount() }
        val capacities = children.mapIndexed { index, child ->
            (child.capacity?.minus(baseUsers[index].size) ?: users.size).coerceIn(0, users.size)
        }
        val options = users.map { user -> user.allowedChildren.shuffled(random).mapNotNull { childIndex[it] }.filter { index ->
            user.userId in children[index].externalUsers || (capacities[index] > 0 &&
                (user.crewId == null || children[index].crewLimit == null ||
                    children[index].crewLimit!! > baseCrews[index].getOrDefault(user.crewId, 0)))
        } }

        // A bucket is needed only when a crew quota can constrain the remaining candidates.
        val crewCandidates = Array(children.size) { mutableMapOf<Long, Int>() }
        users.forEachIndexed { index, user -> user.crewId?.let { crew ->
            options[index].filter { children[it].crewLimit != null && user.userId !in children[it].externalUsers }.forEach {
                crewCandidates[it][crew] = crewCandidates[it].getOrDefault(crew, 0) + 1
            }
        } }
        val source = 0
        val childStart = users.size + 1
        var nextNode = childStart + children.size
        val buckets = children.mapIndexed { index, child ->
            crewCandidates[index].filter { (crew, count) ->
                child.crewLimit != null && child.crewLimit - baseCrews[index].getOrDefault(crew, 0) < count
            }.mapValues { nextNode++ }
        }
        val sink = nextNode
        val graph = Flow(sink + 1, users.size + options.sumOf { it.size } + children.size + buckets.sumOf { it.size })
        buckets.forEachIndexed { index, crews -> crews.forEach { (crew, node) ->
            graph.add(node, childStart + index, children[index].crewLimit!! - baseCrews[index].getOrDefault(crew, 0))
        } }
        val optionEdges = users.mapIndexed { index, user ->
            graph.add(source, index + 1, 1)
            options[index].map { child ->
                // Existing external participation already occupies its slot; claiming it must not count twice.
                val target = if (user.userId in children[child].externalUsers) sink
                    else user.crewId?.let { buckets[child][it] } ?: (childStart + child)
                graph.add(index + 1, target, 1)
            }
        }
        val sinkEdges = children.indices.map { graph.add(childStart + it, sink, 0) }
        val opened = IntArray(children.size)
        var assigned = graph.maxFlow(source, sink)
        while (assigned < users.size) {
            val reachable = children.indices.filter { opened[it] < capacities[it] && graph.reachable(childStart + it) }
            require(reachable.isNotEmpty()) { "Subevents do not have enough capacity within their crew limits" }
            val lowestLoad = reachable.minOf { baseUsers[it].size + opened[it] }
            val lowest = reachable.filter { baseUsers[it].size + opened[it] == lowestLoad }
            val nextLoad = reachable.map { baseUsers[it].size + opened[it] }.filter { it > lowestLoad }.minOrNull()
            val batch = (users.size - assigned + lowest.size - 1) / lowest.size
            val increment = minOf(batch, nextLoad?.minus(lowestLoad) ?: batch)
            lowest.forEach { child ->
                val extra = minOf(increment, capacities[child] - opened[child])
                graph.increase(sinkEdges[child], extra)
                opened[child] += extra
            }
            // Grow the lowest reachable groups, then reroute through residual edges to satisfy restrictions.
            val added = graph.maxFlow(source, sink)
            check(added > 0) { "Allocation flow did not advance" }
            assigned += added
        }
        return locked + users.mapIndexed { index, user ->
            val selected = optionEdges[index].indexOfFirst { graph.remaining(it) == 0 }
            check(selected >= 0)
            GroupizeService.Placement(user.userId, children[options[index][selected]].id, false)
        }
    }

    /** Primitive arrays bound graph memory, and iterative paths avoid stack growth on long exchanges. */
    private class Flow(nodes: Int, edges: Int) {
        private val head = IntArray(nodes) { -1 }
        private val to = IntArray(edges * 2)
        private val next = IntArray(edges * 2)
        private val capacity = IntArray(edges * 2)
        private val level = IntArray(nodes)
        private val cursor = IntArray(nodes)
        private val queue = IntArray(nodes)
        private val path = IntArray(nodes)
        private var size = 0

        fun add(from: Int, target: Int, limit: Int): Int {
            val edge = size
            to[size] = target; capacity[size] = limit; next[size] = head[from]; head[from] = size++
            to[size] = from; next[size] = head[target]; head[target] = size++
            return edge
        }

        fun increase(edge: Int, extra: Int) { capacity[edge] += extra }
        fun remaining(edge: Int) = capacity[edge]
        fun reachable(node: Int) = level[node] >= 0

        fun maxFlow(source: Int, sink: Int): Int {
            var total = 0
            while (levels(source, sink)) {
                head.copyInto(cursor)
                while (send(source, sink)) total++
            }
            return total
        }

        private fun levels(source: Int, sink: Int): Boolean {
            level.fill(-1)
            var first = 0; var last = 0
            queue[last++] = source; level[source] = 0
            while (first < last) {
                val node = queue[first++]
                var edge = head[node]
                while (edge >= 0) {
                    val target = to[edge]
                    if (capacity[edge] > 0 && level[target] < 0) {
                        level[target] = level[node] + 1
                        queue[last++] = target
                    }
                    edge = next[edge]
                }
            }
            return level[sink] >= 0
        }

        private fun send(source: Int, sink: Int): Boolean {
            var node = source; var depth = 0
            while (true) {
                if (node == sink) {
                    for (index in 0 until depth) {
                        capacity[path[index]]--
                        capacity[path[index] xor 1]++
                    }
                    return true
                }
                var edge = cursor[node]
                while (edge >= 0 && (capacity[edge] == 0 || level[to[edge]] != level[node] + 1)) edge = next[edge]
                cursor[node] = edge
                if (edge >= 0) {
                    path[depth++] = edge
                    node = to[edge]
                } else {
                    level[node] = -1
                    if (depth == 0) return false
                    val previous = path[--depth]
                    node = to[previous xor 1]
                    cursor[node] = next[previous]
                }
            }
        }
    }
}
