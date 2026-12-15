package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.featureflag.RequiresFeature
import com.boardbuddy.boardbuddyserver.reservation.application.CleaningDrawService
import org.springframework.web.bind.annotation.*
import java.time.LocalDate

// Held for redesign (#135): staging defaults ON, production stays OFF until the flag is turned on.
@RestController
@RequiresFeature(ReleaseFlags.CLEANING_DRAW)
@RequestMapping("/api/crews/{crewId}/season-house/cleaning-draws")
class CleaningDrawController(private val service: CleaningDrawService) {
    @GetMapping
    fun day(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @RequestParam date: LocalDate) =
        ApiResponse.success(200, "Cleaning draw day retrieved", service.day(accountId, crewId, date))

    @PostMapping("/preview")
    fun preview(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @RequestBody command: CleaningDrawService.PreviewCommand) =
        ApiResponse.success(200, "Cleaning draw previewed", service.preview(accountId, crewId, command))

    data class ConfirmRequest(val redrawReason: String? = null)
    @PostMapping("/{drawId}/confirm")
    fun confirm(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable drawId: Long, @RequestBody request: ConfirmRequest) =
        ApiResponse.success(200, "Cleaning draw confirmed", service.confirm(accountId, crewId, drawId, request.redrawReason))
}
