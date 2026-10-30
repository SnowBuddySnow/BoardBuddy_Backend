package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.Optional

interface AccountRepository : JpaRepository<Account, Long> {
    fun findByPublicCode(publicCode: String): Optional<Account>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select account from Account account where account.id = :id")
    fun findForCrewJoin(@Param("id") id: Long): Optional<Account>

    @Query(
        """
            select account
            from Account account
            left join AccountProfile profile on profile.account = account
            where lower(account.publicCode) like lower(concat('%', :query, '%'))
               or lower(profile.displayName) like lower(concat('%', :query, '%'))
            order by account.createdAt desc, account.id desc
            """
    )
    fun searchForAdministration(@Param("query") query: String, pageable: Pageable): List<Account>
}
