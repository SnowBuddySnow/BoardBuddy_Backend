package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.reservation.application.OperationsTodayService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/crews/{crewId}/operations")
class OperationsTodayController(private val operations: OperationsTodayService) {
    @GetMapping("/today")
    fun today(@CurrentAccount accountId: Long, @PathVariable crewId: Long) =
        ApiResponse.success(200, "Operations today retrieved", operations.today(accountId, crewId))

    @GetMapping("/members/{memberId}/unpaid")
    fun memberUnpaid(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable memberId: Long) =
        ApiResponse.success(200, "Member unpaid items retrieved", mapOf("unpaidCount" to operations.memberUnpaid(accountId, crewId, memberId)))
}
