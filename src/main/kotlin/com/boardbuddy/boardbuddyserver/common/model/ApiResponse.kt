package com.boardbuddy.boardbuddyserver.common.model

/**
 * API 공통 응답 포맷
 * @param T 응답 데이터 타입
 */
class ApiResponse<T>(
    val code: Int,
    val message: String?,
    val data: T? = null
) {
    companion object {
        /**
         * 성공 응답 생성 (data 포함)
         */
        @JvmStatic
        fun <T> success(code: Int, message: String?, data: T?): ApiResponse<T> {
            return ApiResponse(code, message, data)
        }

        /**
         * 성공 응답 생성 (data 없음)
         */
        @JvmStatic
        fun <T> success(code: Int, message: String?): ApiResponse<T> {
            return ApiResponse(code, message, null)
        }

        /**
         * 실패 응답 생성
         */
        @JvmStatic
        fun <T> error(code: Int, message: String?): ApiResponse<T> {
            return ApiResponse(code, message, null)
        }
    }
}
