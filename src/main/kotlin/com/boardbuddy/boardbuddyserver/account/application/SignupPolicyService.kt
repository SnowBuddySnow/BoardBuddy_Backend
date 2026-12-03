package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.SignupPolicy
import com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPolicyRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class SignupPolicyService(
    private val repository: SignupPolicyRepository,
    private val developerAccess: SchoolManagementDeveloperAccess
) {
    @Transactional(readOnly = true)
    fun get(): Snapshot = snapshot(repository.findById(1L).orElseGet { SignupPolicy() })

    fun requireEnabled(type: AccountType) {
        val policy = get()
        val enabled = if (type == AccountType.KUSBF) policy.studentEnabled else policy.regularEnabled
        if (!enabled) {
            val label = if (type == AccountType.KUSBF) "학생" else "일반회원"
            throw ForbiddenException("$label 신규 가입은 일시 중단되었습니다. 기존 회원은 계속 로그인할 수 있습니다.")
        }
    }

    fun requirePhoneAllowed(normalizedPhone: String) {
        if (normalizedPhone.startsWith("+8270") && !get().phone070Enabled) {
            throw ForbiddenException("070 번호의 신규 인증·가입·신청은 현재 허용되지 않습니다. 010 번호를 사용해 주세요.")
        }
    }

    @Transactional
    fun update(developerAccountId: Long, type: AccountType, enabled: Boolean, expectedVersion: Long?): Snapshot {
        return change(developerAccountId, expectedVersion) { policy ->
            require(type == AccountType.REGULAR || type == AccountType.KUSBF) { "REGULAR 또는 KUSBF 유형을 선택해 주세요." }
            if (type == AccountType.KUSBF) policy.studentEnabled = enabled else policy.regularEnabled = enabled
        }
    }

    @Transactional
    fun updatePhone070(developerAccountId: Long, enabled: Boolean, expectedVersion: Long?): Snapshot =
        change(developerAccountId, expectedVersion) { it.phone070Enabled = enabled }

    private fun change(developerAccountId: Long, expectedVersion: Long?, apply: (SignupPolicy) -> Unit): Snapshot {
        if (!developerAccess.isDeveloper(developerAccountId)) {
            throw ForbiddenException("Developer access is required")
        }
        val policy = repository.findById(1L).orElseGet { SignupPolicy() }
        if (policy.version != expectedVersion) throw conflict()
        apply(policy)
        try {
            repository.saveAndFlush(policy)
        } catch (ex: DataIntegrityViolationException) {
            // Concurrent first writes must not overwrite the other developer's policy.
            throw conflict()
        }
        return snapshot(policy)
    }

    private fun conflict() = OptimisticLockingFailureException("Signup policy changed; reload before saving")
    private fun snapshot(policy: SignupPolicy) = Snapshot(policy.regularEnabled, policy.studentEnabled, policy.version, policy.phone070Enabled)
    data class Snapshot(val regularEnabled: Boolean, val studentEnabled: Boolean, val version: Long?, val phone070Enabled: Boolean = false)
}
