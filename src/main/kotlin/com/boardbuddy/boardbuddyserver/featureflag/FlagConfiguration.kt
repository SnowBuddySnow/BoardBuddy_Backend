package com.boardbuddy.boardbuddyserver.featureflag

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.io.ClassPathResource
import tools.jackson.databind.ObjectMapper

@Configuration
class FlagConfiguration {
    @Bean
    fun flagRegistry(mapper: ObjectMapper,
        @Value("\${boardbuddy.feature-flags.environment:local}") environment: String
    ): FlagRegistry {
        require(environment in setOf("local", "test", "ci", "staging", "production", "prod")) {
            "Unknown feature flag environment"
        }
        val document = ClassPathResource("feature-flags.json").inputStream.use {
            mapper.readValue(it, FlagRegistryDocument::class.java)
        }
        return FlagRegistry(document, environment == "staging")
    }

    @Bean(destroyMethod = "close")
    fun flagSnapshotCache(store: FlagStore): FlagSnapshotCache = FlagSnapshotCache(store::load)
}
