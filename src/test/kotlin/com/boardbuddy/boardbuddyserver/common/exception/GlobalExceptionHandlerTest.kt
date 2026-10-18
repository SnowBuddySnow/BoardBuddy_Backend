package com.boardbuddy.boardbuddyserver.common.exception

import jakarta.persistence.OptimisticLockException
import org.junit.jupiter.api.Test
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

class GlobalExceptionHandlerTest {
    @RestController
    class ConflictController {
        @GetMapping("/spring-conflict")
        fun springConflict(): Nothing = throw ObjectOptimisticLockingFailureException("private_events_table", 987L)

        @GetMapping("/jpa-conflict")
        fun jpaConflict(): Nothing = throw OptimisticLockException("private SQL and entity values")

        @GetMapping("/base-conflict")
        fun baseConflict(): Nothing = throw OptimisticLockingFailureException("private SQL")

        @GetMapping("/validation")
        fun validation(): Nothing = throw IllegalArgumentException("Invalid synthetic field")

        @GetMapping("/forbidden")
        fun forbidden(): Nothing = throw ForbiddenException("Not your event")
    }

    private val mvc = MockMvcBuilders.standaloneSetup(ConflictController())
        .setControllerAdvice(GlobalExceptionHandler()).build()

    @Test
    fun optimisticConflictsReturnSafe409WithoutPersistenceDetails() {
        for (path in listOf("/spring-conflict", "/jpa-conflict", "/base-conflict")) {
            mvc.perform(get(path)).andExpect(status().isConflict)
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("This resource was changed by another request. Reload it before saving again."))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private"))))
        }
    }

    @Test
    fun businessValidationAndAuthorizationKeepTheirExistingStatus() {
        mvc.perform(get("/validation")).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Invalid synthetic field"))
        mvc.perform(get("/forbidden")).andExpect(status().isForbidden)
            .andExpect(jsonPath("$.message").value("Not your event"))
    }
}
