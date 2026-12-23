package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseBadgeColor
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseInvitationRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationAccountTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationMessageRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeKind
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.WaitlistReason
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import jakarta.annotation.Resource
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.notification.application.PushOutbox
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(
    MemoHistory::class,
    ReservationBookingService::class,
    SeasonHouseService::class,
    ReservationCancellationService::class,
    StayUsageCharges::class,
    SeasonHouseInvitationService::class,
    SeasonHouseMatrixService::class,
    SeasonPassService::class,
    SeasonUsageService::class,
    StayNotificationService::class,
    StayAnnouncementService::class,
    CrewPermissionService::class,
    SharedSeasonHouseTest.TestConfig::class
)
class SharedSeasonHouseTest {
    // Legacy service scenarios run with the new release OFF; HTTP tests cover explicit ON/OFF.
    @MockitoBean lateinit var flags: FeatureFlags
    @MockitoBean lateinit var push: PushOutbox


    @Resource lateinit var bookingService: ReservationBookingService
    @Resource lateinit var seasonHouseService: SeasonHouseService
    @Resource lateinit var invitationService: SeasonHouseInvitationService
    @Resource lateinit var matrixService: SeasonHouseMatrixService
    @Resource lateinit var passService: SeasonPassService
    @Resource lateinit var usageService: SeasonUsageService
    @Resource lateinit var announcementService: StayAnnouncementService
    @Resource lateinit var accountRepository: AccountRepository
    @Resource lateinit var profileRepository: AccountProfileRepository
    @Resource lateinit var crewRepository: CoreCrewRepository
    @Resource lateinit var membershipRepository: CrewMembershipRepository
    @Resource lateinit var seasonHouseRepository: SeasonHouseRepository
    @Resource lateinit var seasonHouseCrewRepository: SeasonHouseCrewRepository
    @Resource lateinit var seasonHouseInvitationRepository: SeasonHouseInvitationRepository
    @Resource lateinit var reservationDayRepository: ReservationDayRepository
    @Resource lateinit var reservationBookingRepository: ReservationBookingRepository
    @Resource lateinit var notificationMessageRepository: NotificationMessageRepository
    @Resource lateinit var notificationTargetRepository: NotificationAccountTargetRepository
    @Resource lateinit var transactionManager: PlatformTransactionManager

    private val stayDate: LocalDate = LocalDate.of(2026, 6, 5)

    private fun saveCrew(name: String, capacity: Int = 6): CoreCrew {
        return crewRepository.saveAndFlush(
            CoreCrew(
                name = "$name ${SEQ.incrementAndGet()}",
                status = CrewStatus.ACTIVE,
                dailyCapacity = capacity,
                capacityLimited = true,
                reservationPeriodLimitDays = 14,
                crewPin = "1234",
                crewPinHash = "hashed"
            )
        )
    }

    private fun saveMember(crew: CoreCrew, name: String, role: CrewRole = CrewRole.CREW_MEMBER): Account {
        val account = accountRepository.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        profileRepository.saveAndFlush(AccountProfile(account = account, displayName = name, gender = ProfileGender.MALE))
        membershipRepository.saveAndFlush(
            CrewMembership(
                account = account,
                crew = crew,
                role = role,
                managerAccess = role != CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.now(FIXED_CLOCK).minusDays(10)
            )
        )
        return account
    }

    private fun pairSharedHouse(
        capacity: Int,
        guaranteedA: Int,
        guaranteedB: Int
    ): SharedFixture {
        val crewA = saveCrew("연세대학교 스노보드", capacity)
        val crewB = saveCrew("고려대학교 알파인", capacity)
        val managerA = saveMember(crewA, "김운영A", CrewRole.CREW_CAPTAIN)
        val managerB = saveMember(crewB, "박운영B", CrewRole.CREW_CAPTAIN)
        val houseId = seasonHouseService.requireActiveLinkForCrew(crewA.id!!).seasonHouse.id!!

        seasonHouseService.updateCrewLink(
            managerId = managerA.id!!,
            seasonHouseId = houseId,
            targetCrewId = crewA.id!!,
            command = SeasonHouseService.UpdateHouseCrewLinkCommand(
                guaranteedCapacity = guaranteedA,
                displayLabel = "연대보드",
                badgeColor = SeasonHouseBadgeColor.BLUE
            )
        )

        val invite = invitationService.create(
            managerId = managerA.id!!,
            seasonHouseId = houseId,
            proposedGuaranteedCapacity = guaranteedB
        )
        val preview = invitationService.preview(managerB.id!!, invite.token)
        assertThat(preview.hasExistingSeasonHouse).isTrue()
        assertThat(preview.existingUpcomingBookingCount).isZero()

        // Must confirm replacing empty standalone house first
        assertThatThrownBy {
            invitationService.accept(managerB.id!!, invite.token, displayLabel = "고대스키", replaceEmptyExisting = false)
        }.isInstanceOf(SeasonHouseConflictException::class.java)

        val accepted = invitationService.accept(
            accountId = managerB.id!!,
            token = invite.token,
            displayLabel = "고대스키",
            badgeColor = SeasonHouseBadgeColor.EMERALD,
            replaceEmptyExisting = true
        )
        assertThat(accepted.seasonHouse.shared).isTrue()
        assertThat(accepted.appliedGuaranteedCapacity).isEqualTo(guaranteedB)
        return SharedFixture(houseId, crewA, crewB, managerA, managerB)
    }

    @Test
    fun guaranteedQuotaProtectsPartnerCrewAndSharedPoolFillsFirst() {
        // C=6, G_A=2, G_B=2 -> shared pool = 2
        val fx = pairSharedHouse(capacity = 6, guaranteedA = 2, guaranteedB = 2)
        val aMembers = (1..5).map { saveMember(fx.crewA, "연대부원$it") }
        val bMembers = (1..3).map { saveMember(fx.crewB, "고대부원$it") }

        // A can auto-confirm up to 4 (2 guaranteed + 2 shared pool)
        val aResults = aMembers.map { bookingService.reserveMember(it.id!!, fx.crewA.id!!, stayDate, 1) }
        assertThat(aResults.take(4).map { it.status }).containsOnly(ReservationStatus.CONFIRMED)
        assertThat(aResults[4].status).isEqualTo(ReservationStatus.WAITING)

        val dayAfterA = bookingService.getReservationDay(aMembers[0].id!!, fx.crewA.id!!, stayDate)
        assertThat(dayAfterA.shared).isTrue()
        assertThat(dayAfterA.confirmedCount).isEqualTo(4)
        val a5Booking = dayAfterA.reservations.first { it.reservationId == aResults[4].reservationId }
        assertThat(a5Booking.waitlistReason).isEqualTo(WaitlistReason.CREW_QUOTA_FULL)

        // B's 2 guaranteed seats are still protected and auto-confirm
        val b1 = bookingService.reserveMember(bMembers[0].id!!, fx.crewB.id!!, stayDate, 1)
        val b2 = bookingService.reserveMember(bMembers[1].id!!, fx.crewB.id!!, stayDate, 1)
        val b3 = bookingService.reserveMember(bMembers[2].id!!, fx.crewB.id!!, stayDate, 1)
        assertThat(b1.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(b2.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(b3.status).isEqualTo(ReservationStatus.WAITING)

        val dayAfterB = bookingService.getReservationDay(bMembers[0].id!!, fx.crewB.id!!, stayDate)
        assertThat(dayAfterB.confirmedCount).isEqualTo(6)
        assertThat(dayAfterB.reservations.first { it.reservationId == b3.reservationId }.waitlistReason)
            .isEqualTo(WaitlistReason.HOUSE_FULL)
        // Cross-crew real names & short labels visible to members
        assertThat(dayAfterB.reservations.map { it.participantName }).contains("연대부원1", "고대부원1")
        assertThat(dayAfterB.reservations.first { it.participantName == "연대부원1" }.crewShortName).isEqualTo("연대보드")
    }

    @Test
    fun cancellationAutoPromotesOnlyQuotaEligibleCrewWaiter() {
        // C=4, G_A=2, G_B=2 -> strict 2:2 split (shared pool 0)
        val fx = pairSharedHouse(capacity = 4, guaranteedA = 2, guaranteedB = 2)
        val a1 = saveMember(fx.crewA, "A1"); val a2 = saveMember(fx.crewA, "A2"); val a3 = saveMember(fx.crewA, "A3")
        val b1 = saveMember(fx.crewB, "B1"); val b2 = saveMember(fx.crewB, "B2"); val b3 = saveMember(fx.crewB, "B3")

        bookingService.reserveMember(a1.id!!, fx.crewA.id!!, stayDate, 1)
        bookingService.reserveMember(a2.id!!, fx.crewA.id!!, stayDate, 1)
        val rB1 = bookingService.reserveMember(b1.id!!, fx.crewB.id!!, stayDate, 1)
        bookingService.reserveMember(b2.id!!, fx.crewB.id!!, stayDate, 1)

        // Waitlist order: 1st = A3, 2nd = B3
        val wA3 = bookingService.reserveMember(a3.id!!, fx.crewA.id!!, stayDate, 1)
        val wB3 = bookingService.reserveMember(b3.id!!, fx.crewB.id!!, stayDate, 1)
        assertThat(wA3.waitlistPosition).isEqualTo(1)
        assertThat(wB3.waitlistPosition).isEqualTo(2)

        // When B1 cancels, B3 (not A3) must be promoted to honor B's guaranteed quota
        bookingService.cancelReservation(b1.id!!, fx.crewB.id!!, rB1.reservationId!!)
        val reloadedA3 = reservationBookingRepository.findById(wA3.reservationId!!).orElseThrow()
        val reloadedB3 = reservationBookingRepository.findById(wB3.reservationId!!).orElseThrow()
        assertThat(reloadedA3.status).isEqualTo(ReservationStatus.WAITING)
        assertThat(reloadedB3.status).isEqualTo(ReservationStatus.CONFIRMED)
    }

    @Test
    fun managersFromEitherCrewCanApproveWaitlistForQuotaEncroachmentAndCapacityOverride() {
        // C=4, G_A=2, G_B=2
        val fx = pairSharedHouse(capacity = 4, guaranteedA = 2, guaranteedB = 2)
        val a1 = saveMember(fx.crewA, "A1"); val a2 = saveMember(fx.crewA, "A2"); val a3 = saveMember(fx.crewA, "A3")
        val b1 = saveMember(fx.crewB, "B1"); val b2 = saveMember(fx.crewB, "B2")

        bookingService.reserveMember(a1.id!!, fx.crewA.id!!, stayDate, 1)
        bookingService.reserveMember(a2.id!!, fx.crewA.id!!, stayDate, 1)
        // A3 is waitlisted due to CREW_QUOTA_FULL while U=2 < C=4
        val wA3 = bookingService.reserveMember(a3.id!!, fx.crewA.id!!, stayDate, 1)
        assertThat(wA3.status).isEqualTo(ReservationStatus.WAITING)

        // Partner crew manager (managerB) directly approves A3 using B's unused guaranteed seat
        val approval1 = bookingService.approveWaitingBookingByHouse(
            managerId = fx.managerB.id!!,
            seasonHouseId = fx.houseId,
            reservationId = wA3.reservationId!!,
            allowCapacityOverride = false
        )
        assertThat(approval1.booking.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(approval1.encroachedOtherCrewQuota).isTrue()
        assertThat(approval1.exceededHouseCapacity).isFalse()

        // Now U=3 (A=3, B=0). B1 confirms (U=4=C). B2 must enter HOUSE_FULL waitlist (no oversell!)
        val rB1 = bookingService.reserveMember(b1.id!!, fx.crewB.id!!, stayDate, 1)
        val wB2 = bookingService.reserveMember(b2.id!!, fx.crewB.id!!, stayDate, 1)
        assertThat(rB1.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(wB2.status).isEqualTo(ReservationStatus.WAITING)

        // Approving B2 without allowCapacityOverride must fail with CAPACITY_OVERRIDE_REQUIRED
        assertThatThrownBy {
            bookingService.approveWaitingBookingByHouse(fx.managerA.id!!, fx.houseId, wB2.reservationId!!, allowCapacityOverride = false)
        }.isInstanceOf(SeasonHouseConflictException::class.java)
            .extracting("code").isEqualTo("CAPACITY_OVERRIDE_REQUIRED")

        // With allowCapacityOverride = true, managerA can confirm B2 beyond capacity (5/4)
        val approval2 = bookingService.approveWaitingBookingByHouse(
            managerId = fx.managerA.id!!,
            seasonHouseId = fx.houseId,
            reservationId = wB2.reservationId!!,
            allowCapacityOverride = true
        )
        assertThat(approval2.booking.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(approval2.exceededHouseCapacity).isTrue()
    }

    @Test
    fun bothCrewsCanEditSharedPolicyWithOptimisticVersionGuardAndPrivateDataIsolation() {
        val fx = pairSharedHouse(capacity = 8, guaranteedA = 4, guaranteedB = 4)
        val initial = seasonHouseService.getHouse(fx.managerB.id!!, fx.houseId)

        // Partner (CO_HOST) manager updates shared capacity to 10
        val updated = seasonHouseService.updateHousePolicy(
            managerId = fx.managerB.id!!,
            seasonHouseId = fx.houseId,
            command = SeasonHouseService.UpdateHousePolicyCommand(
                expectedVersion = initial.version,
                dailyCapacity = 10
            )
        )
        assertThat(updated.dailyCapacity).isEqualTo(10)
        assertThat(updated.sharedPoolCapacity).isEqualTo(2)

        // Stale version fails with VERSION_CONFLICT
        assertThatThrownBy {
            seasonHouseService.updateHousePolicy(
                managerId = fx.managerA.id!!,
                seasonHouseId = fx.houseId,
                command = SeasonHouseService.UpdateHousePolicyCommand(
                    expectedVersion = initial.version,
                    dailyCapacity = 12
                )
            )
        }.isInstanceOf(SeasonHouseConflictException::class.java)
            .extracting("code").isEqualTo("VERSION_CONFLICT")

        // Reducing capacity below sum of guaranteed quotas (8) is rejected
        assertThatThrownBy {
            seasonHouseService.updateHousePolicy(
                managerId = fx.managerA.id!!,
                seasonHouseId = fx.houseId,
                command = SeasonHouseService.UpdateHousePolicyCommand(dailyCapacity = 7)
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        // Private memo/charge isolation in matrix & day view
        val memberA = saveMember(fx.crewA, "김에이")
        val memberB = saveMember(fx.crewB, "이비이")
        val rA = bookingService.reserveMember(memberA.id!!, fx.crewA.id!!, stayDate, 1)
        bookingService.reserveMember(memberB.id!!, fx.crewB.id!!, stayDate, 1)
        bookingService.updateReservationManagementDetails(
            fx.managerA.id!!, fx.crewA.id!!, rA.reservationId!!, null, "A크루 비공개 메모"
        )

        val matrixForB = matrixService.getMatrix(fx.managerB.id!!, fx.crewB.id!!, stayDate, stayDate)
        assertThat(matrixForB.shared).isTrue()
        assertThat(matrixForB.partnerMembers).hasSize(1)
        assertThat(matrixForB.partnerMembers[0].name).isEqualTo("김에이")
        assertThat(matrixForB.partnerMembers[0].crewShortName).isEqualTo("연대보드")
        assertThat(matrixForB.partnerMembers[0].cells[stayDate.toString()]?.managerMemo).isNull()

        // House-wide announcement hits both crews; crew-scoped announcement hits only own crew
        val houseNotice = announcementService.send(
            fx.managerB.id!!, fx.crewB.id!!, stayDate, "도어락 비번", "1234*", StayAnnouncementService.Scope.HOUSE
        )
        assertThat(houseNotice.recipients.map { it.accountId }).containsExactlyInAnyOrder(memberA.id!!, memberB.id!!)

        val crewNotice = announcementService.send(
            fx.managerB.id!!, fx.crewB.id!!, stayDate, "B크루 강습", "오전 9시 집합", StayAnnouncementService.Scope.CREW
        )
        assertThat(crewNotice.recipients.map { it.accountId }).containsExactly(memberB.id!!)
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun concurrentBookingsAcrossTwoCrewsNeverOversellSharedHouse() {
        val fx = pairSharedHouse(capacity = 6, guaranteedA = 2, guaranteedB = 2)
        val aMembers = (1..10).map { saveMember(fx.crewA, "동시A$it") }
        val bMembers = (1..10).map { saveMember(fx.crewB, "동시B$it") }
        val allCalls = aMembers.map { it to fx.crewA.id!! } + bMembers.map { it to fx.crewB.id!! }

        val ready = CountDownLatch(allCalls.size)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(allCalls.size)
        val futures = allCalls.map { (acc, cid) ->
            pool.submit(Callable {
                ready.countDown()
                start.await(5, TimeUnit.SECONDS)
                bookingService.reserveMember(acc.id!!, cid, stayDate, 1)
            })
        }
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
        start.countDown()
        val results = futures.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()

        assertThat(results.count { it.status == ReservationStatus.CONFIRMED }).isEqualTo(6)
        assertThat(results.count { it.status == ReservationStatus.WAITING }).isEqualTo(14)

        val day = reservationDayRepository.findBySeasonHouseAndReservationDate(
            seasonHouseRepository.findById(fx.houseId).orElseThrow(),
            stayDate
        ).orElseThrow()
        assertThat(day.confirmedCount()).isEqualTo(6L)
        // Both crews got at least their 2 guaranteed seats
        assertThat(day.confirmedCountForCrew(fx.crewA.id!!)).isGreaterThanOrEqualTo(2)
        assertThat(day.confirmedCountForCrew(fx.crewB.id!!)).isGreaterThanOrEqualTo(2)
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun invitationPublicPreviewAndFailureStatesReturnDistinctErrorCodes() {
        val crewA = saveCrew("초대호스트", 10)
        val crewB = saveCrew("초대게스트B", 10)
        val crewC = saveCrew("초대게스트C", 10)
        val managerA = saveMember(crewA, "호스트A", CrewRole.CREW_CAPTAIN)
        val memberB = saveMember(crewB, "일반B", CrewRole.CREW_MEMBER)
        val managerB = saveMember(crewB, "매니저B", CrewRole.CREW_MANAGER)
        val managerC = saveMember(crewC, "매니저C", CrewRole.CREW_CAPTAIN)
        val houseAId = seasonHouseService.requireActiveLinkForCrew(crewA.id!!).seasonHouse.id!!

        val created = invitationService.create(managerA.id!!, houseAId, proposedGuaranteedCapacity = 3, expiresInHours = 24)
        val publicPreview = invitationService.previewPublic(created.token)
        assertThat(publicPreview.seasonHouseName).contains("초대호스트")
        assertThat(publicPreview.proposedGuaranteedCapacity).isEqualTo(3)
        assertThat(publicPreview.connectedCrewCount).isEqualTo(1)

        // Non-manager cannot accept
        assertThatThrownBy {
            invitationService.accept(memberB.id!!, created.token, replaceEmptyExisting = true)
        }.isInstanceOf(ForbiddenException::class.java)

        // Existing house with future booking blocks acceptance with explicit code
        bookingService.reserveMember(memberB.id!!, crewB.id!!, stayDate, 1)
        assertThatThrownBy {
            invitationService.accept(managerB.id!!, created.token, replaceEmptyExisting = true)
        }.isInstanceOfSatisfying(SeasonHouseConflictException::class.java) { ex ->
            assertThat(ex.code).isEqualTo("EXISTING_HOUSE_HAS_UPCOMING_BOOKINGS")
        }

        // Revoked invitation returns INVITATION_REVOKED
        val toRevoke = invitationService.create(managerA.id!!, houseAId, proposedGuaranteedCapacity = 1, expiresInHours = 24)
        invitationService.revoke(managerA.id!!, houseAId, toRevoke.invitation.id)
        assertThatThrownBy {
            invitationService.previewPublic(toRevoke.token)
        }.isInstanceOfSatisfying(SeasonHouseConflictException::class.java) { ex ->
            assertThat(ex.code).isEqualTo("INVITATION_REVOKED")
        }

        // Expired invitation returns INVITATION_EXPIRED
        val toExpire = invitationService.create(managerA.id!!, houseAId, proposedGuaranteedCapacity = 1, expiresInHours = 1)
        val expiredEntity = seasonHouseInvitationRepository.findById(toExpire.invitation.id).orElseThrow()
        expiredEntity.expiresAt = LocalDateTime.now(FIXED_CLOCK).minusMinutes(1)
        seasonHouseInvitationRepository.saveAndFlush(expiredEntity)
        assertThatThrownBy {
            invitationService.preview(managerC.id!!, toExpire.token)
        }.isInstanceOfSatisfying(SeasonHouseConflictException::class.java) { ex ->
            assertThat(ex.code).isEqualTo("INVITATION_EXPIRED")
        }

        // Crew C accepts -> subsequent accept returns INVITATION_USED
        invitationService.accept(managerC.id!!, created.token, displayLabel = "게스트C", replaceEmptyExisting = true)
        assertThatThrownBy {
            invitationService.previewPublic(created.token)
        }.isInstanceOfSatisfying(SeasonHouseConflictException::class.java) { ex ->
            assertThat(ex.code).isEqualTo("INVITATION_USED")
        }

        // Crew C is now in a shared house -> cannot accept another house's invite
        val crewD = saveCrew("다른방D", 8)
        val managerD = saveMember(crewD, "매니저D", CrewRole.CREW_CAPTAIN)
        val houseDId = seasonHouseService.requireActiveLinkForCrew(crewD.id!!).seasonHouse.id!!
        val inviteD = invitationService.create(managerD.id!!, houseDId, proposedGuaranteedCapacity = 2)
        assertThatThrownBy {
            invitationService.accept(managerC.id!!, inviteD.token, replaceEmptyExisting = true)
        }.isInstanceOfSatisfying(SeasonHouseConflictException::class.java) { ex ->
            assertThat(ex.code).isEqualTo("CURRENTLY_IN_SHARED_HOUSE")
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun concurrentInvitationAcceptAllowsOnlyOneCrewToRedeemSingleUseToken() {
        val host = saveCrew("동시초대호스트", 12)
        val candidate1 = saveCrew("후보크루1", 6)
        val candidate2 = saveCrew("후보크루2", 6)
        val hostManager = saveMember(host, "호스트", CrewRole.CREW_CAPTAIN)
        val m1 = saveMember(candidate1, "후보1", CrewRole.CREW_CAPTAIN)
        val m2 = saveMember(candidate2, "후보2", CrewRole.CREW_CAPTAIN)
        val houseId = seasonHouseService.requireActiveLinkForCrew(host.id!!).seasonHouse.id!!
        val invite = invitationService.create(hostManager.id!!, houseId, proposedGuaranteedCapacity = 2)

        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val futures = listOf(m1 to "후보1", m2 to "후보2").map { (mgr, label) ->
            pool.submit(Callable {
                ready.countDown()
                start.await(5, TimeUnit.SECONDS)
                runCatching {
                    invitationService.accept(mgr.id!!, invite.token, displayLabel = label, replaceEmptyExisting = true)
                }
            })
        }
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
        start.countDown()
        val outcomes = futures.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()

        assertThat(outcomes.count { it.isSuccess }).isEqualTo(1)
        val failure = outcomes.single { it.isFailure }.exceptionOrNull()
        assertThat(failure).isInstanceOfSatisfying(SeasonHouseConflictException::class.java) { ex ->
            assertThat(ex.code).isEqualTo("INVITATION_USED")
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun acceptWaitsForAnInFlightBookingAndThenRefusesToDeactivateTheHouseItAttachedTo() {
        val host = saveCrew("교체경쟁호스트", 12)
        val joining = saveCrew("교체경쟁합류", 6)
        val hostManager = saveMember(host, "호스트운영", CrewRole.CREW_CAPTAIN)
        val joiningManager = saveMember(joining, "합류운영", CrewRole.CREW_CAPTAIN)
        val participant = saveMember(joining, "합류부원")
        val hostHouseId = seasonHouseService.requireActiveLinkForCrew(host.id!!).seasonHouse.id!!
        val oldHouse = seasonHouseService.requireActiveLinkForCrew(joining.id!!).seasonHouse
        val invite = invitationService.create(hostManager.id!!, hostHouseId, proposedGuaranteedCapacity = 2)

        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val attempted = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            // Same lock reserveOnce takes first; the booking is uncommitted while accept starts.
            val booking = pool.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    seasonHouseCrewRepository.lockActiveForCrewId(joining.id!!).orElseThrow()
                    val day = reservationDayRepository.saveAndFlush(ReservationDay(seasonHouse = oldHouse, reservationDate = stayDate))
                    reservationBookingRepository.saveAndFlush(
                        ReservationBooking(
                            reservationDay = day,
                            bookingCrew = joining,
                            participantAccount = participant,
                            requestedByAccount = participant,
                            status = ReservationStatus.CONFIRMED
                        )
                    )
                    locked.countDown()
                    check(release.await(15, TimeUnit.SECONDS))
                }
            }
            assertThat(locked.await(15, TimeUnit.SECONDS)).isTrue()
            val accept = pool.submit(Callable {
                attempted.countDown()
                runCatching { invitationService.accept(joiningManager.id!!, invite.token, replaceEmptyExisting = true) }
            })
            assertThat(attempted.await(15, TimeUnit.SECONDS)).isTrue()
            Thread.sleep(500) // let accept reach the link lock and count bookings (pre-fix: before the commit)
            release.countDown()
            booking.get(15, TimeUnit.SECONDS)

            val failure = accept.get(30, TimeUnit.SECONDS).exceptionOrNull()
            assertThat(failure).isInstanceOfSatisfying(SeasonHouseConflictException::class.java) { ex ->
                assertThat(ex.code).isEqualTo("EXISTING_HOUSE_HAS_UPCOMING_BOOKINGS")
            }
            assertThat(seasonHouseRepository.findById(oldHouse.id!!).orElseThrow().active).isTrue()
            assertThat(seasonHouseService.requireActiveLinkForCrew(joining.id!!).seasonHouse.id).isEqualTo(oldHouse.id)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun paygPricingIsPrivateToTheCrewAndRejectsStaleOrPartnerWrites() {
        val fx = pairSharedHouse(capacity = 10, guaranteedA = 4, guaranteedB = 4)
        val before = seasonHouseService.getHouse(fx.managerA.id!!, fx.houseId)
        seasonHouseService.updateCrewLink(fx.managerA.id!!, fx.houseId, fx.crewA.id!!,
            SeasonHouseService.UpdateHouseCrewLinkCommand(expectedVersion = before.version, paygPerNightFeeKrw = 17000))
        assertThat(seasonHouseService.getHouse(fx.managerA.id!!, fx.houseId).crews.single { it.crewId == fx.crewA.id }.paygPerNightFeeKrw).isEqualTo(17000)
        assertThat(seasonHouseService.getHouse(fx.managerB.id!!, fx.houseId).crews.single { it.crewId == fx.crewA.id }.paygPerNightFeeKrw).isNull()
        assertThatThrownBy { seasonHouseService.updateCrewLink(fx.managerB.id!!, fx.houseId, fx.crewA.id!!,
            SeasonHouseService.UpdateHouseCrewLinkCommand(paygPerNightFeeKrw = 1)) }.isInstanceOf(ForbiddenException::class.java)
        assertThatThrownBy { seasonHouseService.updateCrewLink(fx.managerA.id!!, fx.houseId, fx.crewA.id!!,
            SeasonHouseService.UpdateHouseCrewLinkCommand(expectedVersion = before.version, paygPerNightFeeKrw = 1)) }.isInstanceOf(SeasonHouseConflictException::class.java)
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun partnerCrewPrivateDataIsStrictlyIsolatedAcrossPassNotesChargesAndUsage() {
        val fx = pairSharedHouse(capacity = 10, guaranteedA = 4, guaranteedB = 4)
        val memberA = saveMember(fx.crewA, "에이부원")
        val memberB = saveMember(fx.crewB, "비이부원")
        val membershipA = membershipRepository.findAllByCrewIdAndStatus(fx.crewA.id!!, CrewMembershipStatus.ACTIVE)
            .first { it.account.id == memberA.id }

        val rA = bookingService.reserveMember(memberA.id!!, fx.crewA.id!!, stayDate, 1)
        bookingService.reserveMember(memberB.id!!, fx.crewB.id!!, stayDate, 1)

        // Manager B cannot access or edit Crew A's pass
        assertThatThrownBy {
            passService.summary(fx.managerB.id!!, fx.crewA.id!!, memberA.id!!)
        }.isInstanceOf(ForbiddenException::class.java)
        assertThatThrownBy {
            passService.update(fx.managerB.id!!, fx.crewA.id!!, memberA.id!!, SeasonPassService.PassCommand(name = "침범", totalNights = 5))
        }.isInstanceOf(ForbiddenException::class.java)

        // Manager B cannot upsert StayCharge or management memo/payment for Crew A's reservation
        assertThatThrownBy {
            matrixService.upsertCharge(
                fx.managerB.id!!, fx.crewB.id!!,
                SeasonHouseMatrixService.UpsertChargeCommand(
                    chargeKind = StayChargeKind.STAY_USAGE_FEE,
                    reservationId = rA.reservationId!!,
                    paymentStatus = StayChargeStatus.PAID
                )
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy {
            bookingService.updateReservationManagementDetails(
                fx.managerB.id!!, fx.crewB.id!!, rA.reservationId!!, PaymentStatus.PAID, "침범 메모"
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        // Manager B cannot list or add manager notes on Crew A's membership
        assertThatThrownBy {
            matrixService.listMemberNotes(fx.managerB.id!!, fx.crewB.id!!, membershipA.id!!)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            matrixService.addMemberNote(
                fx.managerB.id!!, fx.crewB.id!!, membershipA.id!!,
                SeasonHouseMatrixService.AddManagerNoteCommand(content = "침범 메모")
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        // Crew B's usage summary excludes Crew A's stays completely
        val summaryB = usageService.summary(fx.managerB.id!!, fx.crewB.id!!, stayDate.minusDays(1), stayDate.plusDays(1))
        assertThat(summaryB.members.map { it.id }).contains(memberB.id!!).doesNotContain(memberA.id!!)

        // Manager B cannot edit Crew A's crew-local guest/teaching options, but can coordinate house quota
        assertThatThrownBy {
            seasonHouseService.updateCrewLink(
                fx.managerB.id!!, fx.houseId, fx.crewA.id!!,
                SeasonHouseService.UpdateHouseCrewLinkCommand(guestPerNightFeeKrw = 30000)
            )
        }.isInstanceOf(ForbiddenException::class.java)
        assertThatThrownBy {
            seasonHouseService.updateCrewLink(
                fx.managerB.id!!, fx.houseId, fx.crewA.id!!,
                SeasonHouseService.UpdateHouseCrewLinkCommand(teachingEnabled = true)
            )
        }.isInstanceOf(ForbiddenException::class.java)
    }

    private data class SharedFixture(
        val houseId: Long,
        val crewA: CoreCrew,
        val crewB: CoreCrew,
        val managerA: Account,
        val managerB: Account
    )

    @TestConfiguration
    class TestConfig {
        @Bean
        fun transactionTemplate(transactionManager: PlatformTransactionManager): TransactionTemplate {
            return TransactionTemplate(transactionManager)
        }

        @Bean
        fun clock(): Clock = FIXED_CLOCK
    }

    companion object {
        private val mysql = IntegrationMySql("shared_season_house")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
        private val FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-03T02:00:00Z"), ZoneId.of("Asia/Seoul"))
        private val SEQ = AtomicInteger(100)
    }
}
