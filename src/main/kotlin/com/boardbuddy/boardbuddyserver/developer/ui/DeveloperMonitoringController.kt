package com.boardbuddy.boardbuddyserver.developer.ui

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.developer.application.DeveloperMonitoringService
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/developer/operations")
class DeveloperMonitoringController(private val monitoring: DeveloperMonitoringService) {
    @GetMapping("/daily-summary")
    fun dailySummary(auth: Authentication, @RequestParam(defaultValue = "24") hours: Int):
        ResponseEntity<ApiResponse<DeveloperMonitoringService.DailySummary>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(ApiResponse.success(200, "Developer operation completed", monitoring.dailySummary(auth, hours)))
}
