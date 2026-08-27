package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.SchoolImportService
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/admin/schools")
class SchoolAdminController(private val schoolImportService: SchoolImportService) {

    @GetMapping
    fun listSchools(
        @CurrentAccount accountId: Long
    ): ResponseEntity<ApiResponse<List<SchoolImportService.SchoolCatalogItem>>> {
        return ResponseEntity.ok(
            ApiResponse.success(200, "School catalog", schoolImportService.listSchools(accountId))
        )
    }

    @PostMapping("/import")
    fun importSchools(
        @CurrentAccount accountId: Long,
        @RequestParam(defaultValue = "true") dryRun: Boolean,
        @Valid @RequestBody request: ImportRequest
    ): ResponseEntity<ApiResponse<SchoolImportService.ImportResult>> {
        val result = schoolImportService.importSchools(
            accountId,
            request.schools,
            dryRun
        )
        val status = if (dryRun) 200 else 201
        return ResponseEntity.status(if (dryRun) HttpStatus.OK else HttpStatus.CREATED).body(
            ApiResponse.success(
                status,
                if (dryRun) "School import preview" else "Schools imported",
                result
            )
        )
    }

    data class ImportRequest(
        @field:Valid @field:NotEmpty @field:Size(max = 500) val schools: List<SchoolImportService.SchoolInput>
    )
}
