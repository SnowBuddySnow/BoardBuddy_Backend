package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime

@RestController
@RequestMapping("/api/guests")
class GuestController(
    private val guestRepository: ReservationGuestRepository
) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    fun register(@Valid @RequestBody request: GuestRequest): ApiResponse<GuestResponse> {
        val name = request.name.trim()
        val phoneNumber = request.phoneNumber.replace(Regex("[^0-9]"), "")
        val guest = guestRepository.findByNameAndPhoneNumber(name, phoneNumber)
            .orElseGet {
                guestRepository.save(
                    ReservationGuest(
                        name = name,
                        phoneNumber = phoneNumber
                    )
                )
            }
        return ApiResponse.success(201, "Guest registered", GuestResponse.from(guest))
    }

    data class GuestRequest(
        @field:NotBlank @field:Size(max = 50)
        val name: String = "",

        @field:NotBlank @field:Pattern(regexp = "[0-9 -]{10,20}")
        val phoneNumber: String = ""
    )

    data class GuestResponse(
        val id: Long?,
        val guestCode: String?,
        val name: String,
        val phoneNumber: String,
        val createdAt: LocalDateTime?
    ) {
        companion object {
            fun from(guest: ReservationGuest): GuestResponse {
                return GuestResponse(
                    guest.id,
                    guest.publicCode,
                    guest.name,
                    guest.phoneNumber,
                    guest.createdAt
                )
            }
        }
    }
}
