package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SignupPolicy
import org.springframework.data.jpa.repository.JpaRepository

interface SignupPolicyRepository : JpaRepository<SignupPolicy, Long>
