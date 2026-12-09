package com.boardbuddy.boardbuddyserver.featureflag

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.annotation.Order
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class RequiresFeature(val key: String)

@Configuration
class FlagWebConfiguration(private val flags: FeatureFlags, private val context: ApplicationContext) : WebMvcConfigurer, SmartInitializingSingleton {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(object : HandlerInterceptor {
            override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
                if (handler is HandlerMethod) requirement(handler)?.let { flags.requireEnabled(it.key) }
                return true
            }
        })
    }

    // Reject typos before serving traffic, including when the annotated route is never requested.
    override fun afterSingletonsInstantiated() {
        context.getBeansOfType(RequestMappingHandlerMapping::class.java).values.forEach { mapping ->
            mapping.handlerMethods.values.forEach { handler -> requirement(handler)?.let {
                require(flags.registry.active[it.key]?.kind == FlagKind.RELEASE || it.key in flags.registry.retired) {
                    "Route guards require a registered RELEASE or retired key: ${it.key}"
                }
            } }
        }
    }

    private fun requirement(handler: HandlerMethod): RequiresFeature? =
        AnnotatedElementUtils.findMergedAnnotation(handler.method, RequiresFeature::class.java)
            ?: AnnotatedElementUtils.findMergedAnnotation(handler.beanType, RequiresFeature::class.java)
}

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class FlagNoStoreFilter : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val path = request.requestURI
        if (path == "/api/feature-flags" || path == "/api/operator/developer-controls" || path == "/api/operator/feature-flags" || path.startsWith("/api/operator/feature-flags/")) {
            // Set before security so 401/403/validation failures are also never cached.
            response.setHeader("Cache-Control", "no-store")
        }
        chain.doFilter(request, response)
    }
}

@RestControllerAdvice
class FlagExceptionHandler {
    @ExceptionHandler(FlagException::class)
    fun handle(failure: FlagException): ResponseEntity<ApiResponse<Void>> = ResponseEntity.status(failure.status)
        .body(ApiResponse.error(failure.status, failure.errorCode))
}
