package com.boardbuddy.boardbuddyserver.event.application

import org.assertj.core.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import kotlin.random.Random

class GroupizeAllocatorTest {
    private fun user(id: Long, crew: Long?, vararg children: Long) = GroupizeAllocator.Applicant(id, crew, children.toList())
    private fun child(id: Long, capacity: Int?, limit: Int? = null, external: Set<Long> = emptySet()) =
        GroupizeAllocator.Child(id, capacity, limit, external)

    @Test
    fun balancesGroupsKeepsLockedMembersAndReproducesTheSeed() {
        val users = (2L..5L).map { user(it, null, 10, 11) }
        val children = listOf(child(10, 3), child(11, 3))
        val fixed = listOf(GroupizeService.Placement(1, 10, true))
        val result = GroupizeAllocator.allocate(users, children, fixed, emptyMap(), Random(42))
        assertThat(result).containsAll(fixed)
        assertThat(result.groupingBy { it.childEventId }.eachCount().values).containsExactlyInAnyOrder(2, 3)
        assertThat(GroupizeAllocator.allocate(users, children, fixed, emptyMap(), Random(42))).isEqualTo(result)
    }

    @Test
    fun claimsAnExistingExternalSlotWithoutDoubleCountingAndNeverMovesLockedMembers() {
        val children = listOf(child(10, 1, 1, setOf(1)), child(11, 1, 1))
        val crews = mapOf(1L to 8L, 2L to 8L)
        val result = GroupizeAllocator.allocate(listOf(user(1, 8, 10), user(2, 8, 10, 11)), children,
            emptyList(), crews, Random(1))
        assertThat(result.associate { it.userId to it.childEventId }).isEqualTo(mapOf(1L to 10L, 2L to 11L))
        val fixed = listOf(GroupizeService.Placement(1, 10, true))
        assertThat(GroupizeAllocator.allocate(listOf(user(2, 8, 10, 11)), children, fixed, crews, Random(9))).containsAll(fixed)
    }

    @Test
    fun rejectsActuallyInsufficientCapacityAndUnsatisfiableCrewQuotas() {
        val users = (1L..3L).map { user(it, 1, 10, 11) }
        assertThatThrownBy { GroupizeAllocator.allocate(users, listOf(child(10, 1), child(11, 1)), emptyList(),
            users.associate { it.userId to it.crewId }, Random(1)) }.hasMessageContaining("enough capacity")
        assertThatThrownBy { GroupizeAllocator.allocate(users, listOf(child(10, 3, 1), child(11, 3, 1)), emptyList(),
            users.associate { it.userId to it.crewId }, Random(1)) }.hasMessageContaining("enough capacity")
    }

    @Test
    fun matchesAnExhaustiveFeasibilityOracleWithMixedRestrictionsQuotasExternalSlotsAndLocks() {
        val random = Random(681)
        var checked = 0
        repeat(500) { case ->
            val ids = (1L..random.nextInt(1, 7).toLong()).toList()
            val crews = (ids + listOf(101L, 102L)).associateWith { if (random.nextInt(4) == 0) null else random.nextLong(1, 4) }
            val children = (10L..random.nextInt(10, 14).toLong()).map { id ->
                child(id, if (random.nextInt(5) == 0) null else random.nextInt(1, 5),
                    if (random.nextBoolean()) null else random.nextInt(1, 4),
                    if (random.nextBoolean()) emptySet() else setOf((ids + 101L).random(random)))
            }
            val users = ids.map { id -> GroupizeAllocator.Applicant(id, crews[id], children.filter { random.nextBoolean() }.map { it.id }) }
            val fixed = if (random.nextBoolean() && users[0].allowedChildren.isNotEmpty())
                listOf(GroupizeService.Placement(users[0].userId, users[0].allowedChildren.random(random), true)) else emptyList()
            if (!fits(fixed, children, crews)) return@repeat
            val remaining = users.filter { it.userId !in fixed.map { p -> p.userId } }
            val expected = feasible(remaining, children, crews, fixed)
            val actual = runCatching { GroupizeAllocator.allocate(remaining, children, fixed, crews, Random(case)) }
            assertThat(actual.isSuccess).describedAs("fixture $case").isEqualTo(expected)
            actual.getOrNull()?.let { placements ->
                assertThat(placements.map { it.userId }.toSet()).isEqualTo(ids.toSet())
                assertThat(placements).containsAll(fixed)
                assertThat(fits(placements, children, crews)).isTrue()
                assertThat(placements.all { it.childEventId in users.single { u -> u.userId == it.userId }.allowedChildren }).isTrue()
            }
            checked++
        }
        assertThat(checked).isGreaterThan(300)
    }

    @Test @Timeout(10)
    fun allocatesTheSupportedFiveThousandMemberPoolWithoutExponentialSearch() {
        val children = (1L..50L).map { child(it, 100) }
        val users = (1L..5000L).map { user(it, it, *children.map { c -> c.id }.toLongArray()) }
        val result = GroupizeAllocator.allocate(users, children, emptyList(), users.associate { it.userId to it.crewId }, Random(42))
        assertThat(result).hasSize(5000)
        assertThat(result.groupingBy { it.childEventId }.eachCount().values).allMatch { it == 100 }
    }

    private fun fits(plan: List<GroupizeService.Placement>, children: List<GroupizeAllocator.Child>, crews: Map<Long, Long?>) =
        children.all { child ->
            val occupied = child.externalUsers + plan.filter { it.childEventId == child.id }.map { it.userId }
            (child.capacity == null || occupied.size <= child.capacity) &&
                (child.crewLimit == null || occupied.mapNotNull { crews[it] }.groupingBy { it }.eachCount().values.all { it <= child.crewLimit })
        }

    private fun feasible(users: List<GroupizeAllocator.Applicant>, children: List<GroupizeAllocator.Child>,
                         crews: Map<Long, Long?>, plan: List<GroupizeService.Placement>): Boolean {
        if (users.isEmpty()) return true
        val first = users.first()
        return first.allowedChildren.any { child ->
            val next = plan + GroupizeService.Placement(first.userId, child)
            fits(next, children, crews) && feasible(users.drop(1), children, crews, next)
        }
    }
}
