package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.event.application.NonMemberConversionService
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/accounts/non-member-conversion")
class NonMemberConversionController(
    private val conversionService: NonMemberConversionService
) {
    @PostMapping("/prefill")
    fun prefill(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: ConversionTokenRequest
    ): ResponseEntity<ApiResponse<NonMemberConversionService.ConversionPrefillView>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
            ApiResponse.success(200, "Non-member conversion prefill retrieved", conversionService.prefill(accountId, request.conversionToken))
        )

    @PostMapping("/link")
    fun link(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: ConversionTokenRequest
    ): ResponseEntity<ApiResponse<NonMemberConversionService.ConversionLinkResult>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
            ApiResponse.success(200, "Non-member applications linked", conversionService.linkExistingActiveAccount(accountId, request.conversionToken))
        )

    data class ConversionTokenRequest(
        @field:NotBlank @field:Size(max = 64) val conversionToken: String
    )
}
