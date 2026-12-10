package com.boardbuddy.boardbuddyserver.featureflag

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class FlagRegistryTest {
    private val release = FlagDefinition("checkout", FlagKind.RELEASE, true, "owner", 123, "2027-02-01")
    private val ops = FlagDefinition("worker", FlagKind.OPS)
    private val retired = RetiredFlag("old-search", true, true)

    @Test fun `retired wins over rows and missing rows use environment defaults`() {
        val document = FlagRegistryDocument(listOf(release, ops), listOf(retired))
        val prod = FlagRegistry(document, false)
        val staging = FlagRegistry(document, true)
        assertThat(prod.resolve("checkout", emptyMap())).isEqualTo(FlagValue(false, FlagSource.DEFAULT))
        assertThat(staging.resolve("checkout", emptyMap()).enabled).isTrue()
        assertThat(prod.resolve("worker", emptyMap()).enabled).isTrue()
        assertThat(prod.resolve("worker", mapOf("worker" to false))).isEqualTo(FlagValue(false, FlagSource.ROW))
        assertThat(prod.resolve("old-search", mapOf("old-search" to false))).isEqualTo(FlagValue(true, FlagSource.RETIRED))
        assertThat(prod.publicValues(emptyMap())).containsExactlyInAnyOrderEntriesOf(mapOf("checkout" to false, "old-search" to true))
        assertThrows<FlagException> { prod.resolve("typo", emptyMap()) }
        assertThrows<FlagException> { prod.requireActive("old-search") }
    }

    @Test fun `invalid registries never start`() {
        val invalid = listOf(
            FlagRegistryDocument(listOf(release, release), emptyList()),
            FlagRegistryDocument(listOf(release), listOf(RetiredFlag(release.key, true))),
            FlagRegistryDocument(listOf(ops.copy(key = "Uppercase")), emptyList()),
            FlagRegistryDocument(listOf(ops.copy(key = "a".repeat(65))), emptyList()),
            FlagRegistryDocument(listOf(ops.copy(clientVisible = true)), emptyList()),
            FlagRegistryDocument(listOf(release.copy(owner = " ")), emptyList()),
            FlagRegistryDocument(listOf(release.copy(ticket = 0)), emptyList()),
            FlagRegistryDocument(listOf(release.copy(removeBy = "2027-99-01")), emptyList())
        )
        invalid.forEach { document -> assertThrows<RuntimeException> { FlagRegistry(document, false) } }
    }
}
