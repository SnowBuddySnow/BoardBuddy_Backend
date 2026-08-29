package com.boardbuddy.boardbuddyserver.common.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "boardbuddy.web")
class WebCorsProperties(
    var allowedOrigins: List<String> = listOf("http://localhost:5173")
)
