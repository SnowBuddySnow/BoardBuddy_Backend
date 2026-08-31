package com.boardbuddy.boardbuddyserver.common.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.actuate.info.Info
import org.springframework.boot.actuate.info.InfoContributor
import org.springframework.stereotype.Component

@Component
class BuildRevisionInfoContributor(
    @Value("\${boardbuddy.build.revision:local}") private val revision: String
) : InfoContributor {
    override fun contribute(builder: Info.Builder) {
        builder.withDetail("revision", revision)
    }
}
