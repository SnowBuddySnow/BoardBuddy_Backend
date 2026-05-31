package com.boardbuddies.boardbuddiesserver.api.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Party;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyJoinPolicy;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyMember;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyMemberRole;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyMemberStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyStatus;
import com.boardbuddies.boardbuddiesserver.dto.common.ApiResponse;
import com.boardbuddies.boardbuddiesserver.service.foundation.CreatePartyCommand;
import com.boardbuddies.boardbuddiesserver.service.foundation.PartyService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/parties")
@RequiredArgsConstructor
public class PartyController {

    private final PartyService partyService;

    @PostMapping
    public ResponseEntity<ApiResponse<PartyResponse>> createParty(
            @Valid @RequestBody PartyCreateRequest request
    ) {
        Party party = partyService.createParty(request.hostAccountId(), new CreatePartyCommand(
                request.title(),
                request.description(),
                request.startsAt(),
                request.locationName(),
                request.capacity(),
                request.joinPolicy()
        ));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Party created", PartyResponse.from(
                        party,
                        partyService.countJoinedMembers(party.getId())
                )));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<PartyResponse>>> listOpenParties() {
        List<PartyResponse> response = partyService.listOpenParties().stream()
                .map(party -> PartyResponse.from(party, partyService.countJoinedMembers(party.getId())))
                .toList();

        return ResponseEntity.ok(ApiResponse.success(200, "Parties found", response));
    }

    @GetMapping("/{partyId}")
    public ResponseEntity<ApiResponse<PartyResponse>> getParty(@PathVariable Long partyId) {
        Party party = partyService.getParty(partyId);

        return ResponseEntity.ok(ApiResponse.success(200, "Party found", PartyResponse.from(
                party,
                partyService.countJoinedMembers(partyId)
        )));
    }

    @PostMapping("/{partyId}/members")
    public ResponseEntity<ApiResponse<PartyMemberResponse>> joinParty(
            @PathVariable Long partyId,
            @Valid @RequestBody PartyJoinRequest request
    ) {
        PartyMember member = partyService.joinParty(request.accountId(), partyId);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Party joined", PartyMemberResponse.from(member)));
    }

    @DeleteMapping("/{partyId}/members/me")
    public ResponseEntity<ApiResponse<Void>> leaveParty(
            @PathVariable Long partyId,
            @RequestParam Long accountId
    ) {
        partyService.leaveParty(accountId, partyId);

        return ResponseEntity.ok(ApiResponse.success(200, "Party left"));
    }

    @PostMapping("/{partyId}/cancel")
    public ResponseEntity<ApiResponse<PartyResponse>> cancelParty(
            @PathVariable Long partyId,
            @Valid @RequestBody PartyCancelRequest request
    ) {
        Party party = partyService.cancelParty(request.hostAccountId(), partyId);

        return ResponseEntity.ok(ApiResponse.success(200, "Party canceled", PartyResponse.from(
                party,
                partyService.countJoinedMembers(partyId)
        )));
    }

    public record PartyCreateRequest(
            @NotNull Long hostAccountId,
            @NotBlank @Size(max = 100) String title,
            String description,
            @NotNull LocalDateTime startsAt,
            @NotBlank @Size(max = 200) String locationName,
            @Min(1) @Max(100) Integer capacity,
            PartyJoinPolicy joinPolicy
    ) {
    }

    public record PartyJoinRequest(
            @NotNull Long accountId
    ) {
    }

    public record PartyCancelRequest(
            @NotNull Long hostAccountId
    ) {
    }

    public record PartyResponse(
            Long partyId,
            Long hostAccountId,
            String title,
            String description,
            LocalDateTime startsAt,
            String locationName,
            Integer capacity,
            PartyStatus status,
            PartyJoinPolicy joinPolicy,
            long joinedCount
    ) {
        static PartyResponse from(Party party, long joinedCount) {
            return new PartyResponse(
                    party.getId(),
                    party.getHostAccount().getId(),
                    party.getTitle(),
                    party.getDescription(),
                    party.getStartsAt(),
                    party.getLocationName(),
                    party.getCapacity(),
                    party.getStatus(),
                    party.getJoinPolicy(),
                    joinedCount
            );
        }
    }

    public record PartyMemberResponse(
            Long partyMemberId,
            Long partyId,
            Long accountId,
            PartyMemberRole role,
            PartyMemberStatus status,
            LocalDateTime joinedAt
    ) {
        static PartyMemberResponse from(PartyMember member) {
            return new PartyMemberResponse(
                    member.getId(),
                    member.getParty().getId(),
                    member.getAccount().getId(),
                    member.getRole(),
                    member.getStatus(),
                    member.getJoinedAt()
            );
        }
    }
}
