package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewAdminService
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

@RestController
@RequestMapping("/api/admin/crews")
class CrewAdminController(
    private val crewAdminService: CrewAdminService
) {

    @GetMapping
    fun getAdminData(
        @CurrentAccount accountId: Long,
        @RequestParam(defaultValue = "false") mine: Boolean
    ): ResponseEntity<ApiResponse<AdminCrewDataResponse>> {
        val data = crewAdminService.getAdminData(accountId, mine)
        return ResponseEntity.ok(
            ApiResponse.success(
                200, "Crew administration data retrieved",
                AdminCrewDataResponse(
                    crews = data.crews.map { crew ->
                        CrewResponse.from(
                            crew,
                            if (crew.requestedBy == null) null
                            else data.requesterDetails[crew.requestedBy?.id]
                        )
                    },
                    schools = data.schools.map { SchoolResponse.from(it) },
                    developerAccess = data.developerAccess
                )
            )
        )
    }

    @PostMapping
    fun createCrew(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: CreateCrewRequest
    ): ResponseEntity<ApiResponse<CrewResponse>> {
        val crew = crewAdminService.create(accountId, request.toCommand())
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(
                ApiResponse.success(
                    201, "Crew created",
                    CrewResponse.from(crew, crewAdminService.requesterDetails(crew))
                )
            )
    }

    @PostMapping("/unmanaged")
    fun registerUnmanaged(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: DirectoryRequest
    ): ApiResponse<List<CrewResponse>> {
        val created = crewAdminService.registerUnmanaged(accountId, request.crews.map {
            CrewAdminService.DirectoryEntry(it.name, it.schoolId)
        })
        return ApiResponse.success(200, "Unmanaged crews registered", created.map { CrewResponse.from(it, null) })
    }

    data class DirectoryRequest(@field:Valid @field:Size(min = 1, max = 100) val crews: List<DirectoryEntry>)
    data class DirectoryEntry(@field:NotBlank @field:Size(max = 50) val name: String, val schoolId: Long? = null)

    @PostMapping("/{crewId}/approval")
    fun reviewCrew(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: ReviewCrewRequest
    ): ResponseEntity<ApiResponse<CrewResponse>> {
        val crew = crewAdminService.review(accountId, crewId, request.toCommand())
        return ResponseEntity.ok(
            ApiResponse.success(
                200, "Crew creation request reviewed",
                CrewResponse.from(crew, crewAdminService.requesterDetails(crew))
            )
        )
    }

    @PutMapping("/{crewId}/school-affiliation")
    fun affiliateSchool(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: SchoolAffiliationRequest
    ): ResponseEntity<ApiResponse<CrewResponse>> {
        val crew = crewAdminService.affiliateSchool(accountId, crewId, request.schoolId)
        return ResponseEntity.ok(
            ApiResponse.success(
                200, "Crew school affiliation updated",
                CrewResponse.from(crew, crewAdminService.requesterDetails(crew))
            )
        )
    }

    data class CreateCrewRequest(
        @field:NotBlank @field:Size(max = 50) val name: String,
        @field:Size(max = 500) val profileImageUrl: String? = null
    ) {
        fun toCommand(): CrewAdminService.CreateCrewCommand {
            return CrewAdminService.CreateCrewCommand(name, profileImageUrl)
        }
    }

    data class ReviewCrewRequest(
        @field:NotNull val decision: CrewAdminService.CrewApprovalDecision,
        @field:Size(max = 500) val note: String? = null
    ) {
        fun toCommand(): CrewAdminService.ReviewCrewCommand {
            return CrewAdminService.ReviewCrewCommand(decision, note)
        }
    }

    data class SchoolAffiliationRequest(
        @field:NotNull val schoolId: Long
    )

    data class AdminCrewDataResponse(
        val crews: List<CrewResponse>,
        val schools: List<SchoolResponse>,
        val developerAccess: Boolean
    )

    data class SchoolResponse(
        val id: Long?,
        val schoolCode: String,
        val name: String
    ) {
        companion object {
            fun from(school: School): SchoolResponse {
                return SchoolResponse(school.id, school.publicCode ?: "", school.name)
            }
        }
    }

    data class CrewResponse(
        val id: Long?,
        val crewCode: String,
        val name: String,
        val schoolId: Long?,
        val schoolName: String?,
        val status: CrewStatus,
        val unmanaged: Boolean,
        val approvalStatus: CrewApprovalStatus,
        val requestedByAccountId: Long?,
        val requestedByName: String?,
        val requestedBySchoolId: Long?,
        val requestedBySchoolName: String?,
        val reviewedByAccountId: Long?,
        val reviewedAt: LocalDateTime?,
        val approvalNote: String?,
        val seasonHouseActive: Boolean,
        val kusbfAssociated: Boolean,
        val dailyCapacity: Int,
        val capacityLimited: Boolean,
        val reservationPeriodLimitDays: Int,
        val reservationOpenDay: DayOfWeek?,
        val reservationOpenTime: LocalTime?,
        val reservationOpenOffsetDays: Int?,
        val profileImageUrl: String?,
        val createdAt: LocalDateTime?
    ) {
        companion object {
            fun from(crew: CoreCrew, requester: CrewAdminService.RequesterDetails?): CrewResponse {
                val school = crew.affiliatedSchool
                return CrewResponse(
                    id = crew.id,
                    crewCode = crew.publicCode ?: "",
                    name = crew.name,
                    schoolId = school?.id,
                    schoolName = school?.name,
                    status = crew.status,
                    unmanaged = crew.unmanaged,
                    approvalStatus = crew.approvalStatus,
                    requestedByAccountId = crew.requestedBy?.id,
                    requestedByName = requester?.name,
                    requestedBySchoolId = requester?.schoolId,
                    requestedBySchoolName = requester?.schoolName,
                    reviewedByAccountId = crew.reviewedBy?.id,
                    reviewedAt = crew.reviewedAt,
                    approvalNote = crew.approvalNote,
                    seasonHouseActive = crew.isSeasonHouseActive(),
                    kusbfAssociated = crew.isKusbfAssociated(),
                    dailyCapacity = crew.dailyCapacity,
                    capacityLimited = java.lang.Boolean.TRUE == crew.capacityLimited,
                    reservationPeriodLimitDays = crew.reservationPeriodLimitDays,
                    reservationOpenDay = crew.reservationOpenDay,
                    reservationOpenTime = crew.reservationOpenTime,
                    reservationOpenOffsetDays = crew.reservationOpenOffsetDays,
                    profileImageUrl = crew.profileImageUrl,
                    createdAt = crew.createdAt
                )
            }
        }
    }
}
