package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventAllowedCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.mock
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@ExtendWith(MockitoExtension::class)
class EventServiceTimeTest {

    companion object {
        private val SEOUL = ZoneId.of("Asia/Seoul")
    }

    @Mock lateinit var collaboration: EventCrewCollaborationService
    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var crewMembershipRepository: CrewMembershipRepository
    @Mock lateinit var organizerGroupService: OrganizerGroupService
    @Mock lateinit var eventRepository: EventRepository
    @Mock lateinit var participantRepository: EventParticipantRepository
    @Mock lateinit var allowedCrewRepository: EventAllowedCrewRepository
    @Mock lateinit var participantConsentRepository: EventParticipantConsentRepository
    @Mock lateinit var consentService: EventConsentService

    @Test
    fun eventCanBeJoinedAfterApplicationStartInApplicationTimezone() {
        val clock = Clock.fixed(Instant.parse("2035-08-17T13:32:00Z"), SEOUL)
        val service = serviceWith(clock)
        val account = Account(id = 1L, isPlatformAdmin = true)
        val event = joinableEvent(LocalDateTime.of(2035, 8, 17, 22, 31))

        assertThat(service.canJoinEvent(account, event)).isTrue()
    }

    @Test
    fun eventCannotBeJoinedBeforeApplicationStartInApplicationTimezone() {
        val clock = Clock.fixed(Instant.parse("2035-08-17T13:30:00Z"), SEOUL)
        val service = serviceWith(clock)
        val account = Account(id = 1L, isPlatformAdmin = true)
        val event = joinableEvent(LocalDateTime.of(2035, 8, 17, 22, 31))

        assertThat(service.canJoinEvent(account, event)).isFalse()
    }

    private fun serviceWith(clock: Clock): EventService {
        return EventService(
            clock,
            accountRepository,
            crewMembershipRepository,
            organizerGroupService,
            eventRepository,
            participantRepository,
            allowedCrewRepository,
            participantConsentRepository,
            consentService,
            collaboration,
            mock(),
            mock(),
            mock()
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["2035-08-18T00:59:59Z", "2035-08-18T01:00:00Z", "2035-08-18T01:00:01Z"])
    fun admissionClosesAtTheExactKoreanStartTime(instant: String) {
        val service = serviceWith(Clock.fixed(Instant.parse(instant), SEOUL))
        assertThat(service.canJoinEvent(Account(id = 1L, isPlatformAdmin = true),
            joinableEvent(LocalDateTime.of(2035, 8, 17, 22, 31))))
            .isEqualTo(instant == "2035-08-18T00:59:59Z")
    }

    private fun joinableEvent(applicationStartsAt: LocalDateTime): Event {
        return Event(
            id = 10L,
            title = "Test Event",
            startsAt = LocalDateTime.of(2035, 8, 18, 10, 0),
            applicationStartsAt = applicationStartsAt,
            capacity = 10,
            kusbfAssociated = false,
            status = EventStatus.OPEN,
            visibilityType = VisibilityType.PUBLIC,
            joinPolicy = JoinPolicy.INSTANT,
            createdByUserId = 1L,
            organizerGroup = com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup(name = "Test Group")
        )
    }
}
