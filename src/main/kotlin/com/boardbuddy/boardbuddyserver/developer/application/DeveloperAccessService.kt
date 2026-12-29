package com.boardbuddy.boardbuddyserver.developer.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.developer.domain.*
import com.boardbuddy.boardbuddyserver.developer.infrastructure.*
import org.springframework.data.domain.PageRequest
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat

data class DeveloperAgentPrincipal(val developerAccountId: Long, val grantId: String)
data class DeveloperActor(val accountId: Long, val grantId: String? = null)

@Service
class DeveloperAccessService(
    private val accounts: AccountRepository,
    private val developers: SchoolManagementDeveloperAccess,
    private val grants: DeveloperAgentGrantRepository,
    private val audits: DeveloperOperationAuditRepository,
    private val mapper: ObjectMapper,
    private val clock: Clock
) {
    /** Called inside each operation transaction, so revocation waits for in-flight operations. */
    fun authorize(authentication: Authentication, scope: DeveloperScope): DeveloperActor {
        val principal = authentication.principal
        if (principal is DeveloperAgentPrincipal) {
            val grant = grants.lockForUse(principal.grantId).orElseThrow { ForbiddenException("Agent grant unavailable") }
            requireUsable(grant)
            if (grant.developerAccountId != principal.developerAccountId || scope.name !in grant.scopes.split(',')) {
                throw ForbiddenException("Agent grant does not allow this operation")
            }
            return DeveloperActor(grant.developerAccountId, grant.id)
        }
        return requireHuman(authentication)
    }

    fun requireHuman(authentication: Authentication): DeveloperActor {
        val accountId = authentication.principal as? Long
            ?: throw ForbiddenException("A developer account session is required")
        requireDeveloper(accountId)
        return DeveloperActor(accountId)
    }

    @Transactional(readOnly = true)
    fun authenticate(token: String): DeveloperAgentPrincipal? {
        if (!token.matches(Regex("bbops_[A-Za-z0-9_-]{43}"))) return null
        val grant = grants.findByTokenHash(hash(token)).orElse(null) ?: return null
        try { requireUsable(grant) } catch (_: ForbiddenException) { return null }
        return DeveloperAgentPrincipal(grant.developerAccountId, grant.id)
    }

    @Transactional
    fun issue(authentication: Authentication, agentName: String, scopes: Set<DeveloperScope>, minutes: Int, reason: String): IssuedGrant {
        val actor = requireHuman(authentication)
        require(agentName.trim().length in 1..100 && scopes.isNotEmpty() &&
            minutes in 1..DeveloperScope.maxGrantMinutes(scopes)) { "Invalid agent grant" }
        validateReason(reason)
        // Serialize issuance per developer to bound the number of active credentials.
        accounts.findForCrewJoin(actor.accountId).orElseThrow { ForbiddenException("Developer unavailable") }
        val now = LocalDateTime.now(clock)
        require(grants.countByDeveloperAccountIdAndRevokedAtIsNullAndExpiresAtAfter(actor.accountId, now) < 20) {
            "Revoke an active grant before issuing more"
        }
        val token = "bbops_" + Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
        val grant = grants.save(DeveloperAgentGrant(developerAccountId = actor.accountId, agentName = agentName.trim(),
            tokenHash = hash(token), scopes = scopes.map { requireNotNull(it) { "Invalid grant scope" }.name }.sorted().joinToString(","),
            expiresAt = now.plusMinutes(minutes.toLong()), createdAt = now))
        audit(actor, "AGENT_GRANT_ISSUE", "AGENT_GRANT", grant.id, reason, null, GrantView.from(grant))
        return IssuedGrant(GrantView.from(grant), token)
    }

    @Transactional(readOnly = true)
    fun list(authentication: Authentication): List<GrantView> {
        val actor = requireHuman(authentication)
        // Active credentials are always listed, however much history sits in front of them.
        val active = grants.findActive(actor.accountId, LocalDateTime.now(clock))
        val recent = grants.findAllByDeveloperAccountIdOrderByCreatedAtDesc(actor.accountId, PageRequest.of(0, 100))
        return (active + recent).distinctBy { it.id }.sortedByDescending { it.createdAt }.map(GrantView::from)
    }

    @Transactional
    fun revoke(authentication: Authentication, grantId: String, reason: String): GrantView {
        val actor = requireHuman(authentication)
        val grant = grants.lockForRevoke(grantId).filter { it.developerAccountId == actor.accountId }
            .orElseThrow { ResourceNotFoundException("Agent grant not found") }
        val before = GrantView.from(grant)
        if (grant.revokedAt == null) grant.revokedAt = LocalDateTime.now(clock)
        val after = GrantView.from(grant)
        audit(actor, "AGENT_GRANT_REVOKE", "AGENT_GRANT", grant.id, reason, before, after)
        return after
    }

    fun audit(actor: DeveloperActor, operation: String, type: String, id: String, reason: String, before: Any?, after: Any?) {
        validateReason(reason)
        audits.save(DeveloperOperationAudit(developerAccountId = actor.accountId, agentGrantId = actor.grantId,
            operation = operation, resourceType = type, resourceId = id, reason = reason.trim(),
            beforeState = before?.let(mapper::writeValueAsString), afterState = after?.let(mapper::writeValueAsString),
            createdAt = LocalDateTime.now(clock)))
    }

    private fun requireDeveloper(accountId: Long): Account {
        if (!developers.isDeveloper(accountId)) throw ForbiddenException("Developer access is required")
        return accounts.findById(accountId).filter(Account::isActive).orElseThrow { ForbiddenException("Active developer required") }
    }
    private fun requireUsable(grant: DeveloperAgentGrant) {
        if (grant.revokedAt != null || !grant.expiresAt.isAfter(LocalDateTime.now(clock))) throw ForbiddenException("Agent grant unavailable")
        requireDeveloper(grant.developerAccountId)
    }
    private fun validateReason(reason: String) { require(reason.trim().length in 3..500) { "A reason of 3 to 500 characters is required" } }
    private fun hash(token: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

    data class IssuedGrant(val grant: GrantView, val token: String)
    data class GrantView(val id: String, val developerAccountId: Long, val agentName: String, val scopes: Set<DeveloperScope>,
        val expiresAt: LocalDateTime, val createdAt: LocalDateTime, val revokedAt: LocalDateTime?) {
        companion object { fun from(g: DeveloperAgentGrant) = GrantView(g.id, g.developerAccountId, g.agentName,
            g.scopes.split(',').map(DeveloperScope::valueOf).toSet(), g.expiresAt, g.createdAt, g.revokedAt) }
    }
}
