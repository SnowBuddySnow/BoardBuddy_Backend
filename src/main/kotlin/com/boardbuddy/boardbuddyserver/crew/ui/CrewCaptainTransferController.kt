package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewCaptainTransferService
import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/crews/{crewId}/captain/transfer")
class CrewCaptainTransferController(private val service: CrewCaptainTransferService) {
    @PostMapping
    fun transfer(@CurrentAccount accountId: Long, @PathVariable crewId: Long,
        @Valid @RequestBody request: TransferRequest): ApiResponse<Void> {
        service.transfer(accountId, crewId, request.targetAccountId)
        return ApiResponse.success(200, "Crew captaincy transferred", null)
    }
    data class TransferRequest(@field:Positive val targetAccountId: Long)
}
