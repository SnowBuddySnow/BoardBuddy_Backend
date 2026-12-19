package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.NativeLoginHandoffService
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** Moves a sign-in finished on the Web into the native app. See [NativeLoginHandoffService]. */
@RestController
class NativeLoginHandoffController(private val service: NativeLoginHandoffService) {

    /**
     * Called by the Web inside the app's sign-in browser, with its refresh token in the body. Public:
     * the refresh token is the credential, and the Web session it belongs to ends here.
     */
    @PostMapping("/api/auth/native-handoff")
    fun create(@RequestBody request: CreateRequest): ResponseEntity<ApiResponse<CreateResponse>> =
        ResponseEntity.ok().header("Cache-Control", "no-store").body(
            ApiResponse.success(200, "Native sign-in handoff created", CreateResponse(service.create(request.refreshToken, request.codeChallenge)))
        )

    /** Called by the app with the code from the redirect and its own verifier. Issues a native session. */
    @PostMapping("/api/auth/native-handoff/redeem")
    fun redeem(@RequestBody request: RedeemRequest): ResponseEntity<ApiResponse<RedeemResponse>> {
        val redeemed = service.redeem(request.code, request.codeVerifier)
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(
            ApiResponse.success(
                200,
                "Native sign-in handoff redeemed",
                RedeemResponse(redeemed.accountId, redeemed.status, redeemed.userType, redeemed.accessToken, redeemed.refreshToken)
            )
        )
    }

    data class CreateRequest(val refreshToken: String? = null, val codeChallenge: String? = null) {
        override fun toString() = "CreateRequest(codeChallenge=$codeChallenge)"
    }
    data class CreateResponse(val code: String)
    data class RedeemRequest(val code: String? = null, val codeVerifier: String? = null)
    data class RedeemResponse(
        val accountId: Long,
        val status: AccountStatus,
        val userType: AccountType,
        val accessToken: String,
        val refreshToken: String
    )
}
