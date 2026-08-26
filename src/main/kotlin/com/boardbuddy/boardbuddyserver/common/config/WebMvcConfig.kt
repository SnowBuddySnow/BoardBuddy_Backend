package com.boardbuddy.boardbuddyserver.common.config

import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
class WebMvcConfig : WebMvcConfigurer {

    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        // Map /uploads/** URL to the local uploads directory
        registry.addResourceHandler("/uploads/**")
            .addResourceLocations("file:uploads/")
    }
}
