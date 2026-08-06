package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.*;
import com.boardbuddy.boardbuddyserver.account.infrastructure.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PhoneVerificationService {
    private final AccountRepository accountRepository;
    private final AccountProfileRepository accountProfileRepository;
    private final SocialIdentityRepository socialIdentityRepository;
    private final VerifiedPhoneIdentityRepository phoneIdentityRepository;
    private final PhoneVerificationChallengeRepository challengeRepository;
    private final PhoneVerificationSender sender;
    private final FoundationAuthProperties authProperties;
    private final FoundationJwtService jwtService;
    private final SecureRandom secureRandom = new SecureRandom();

    @Transactional
    public ChallengeStarted start(Long accountId, String phoneNumber) {
        accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        String normalized = normalizeKoreanMobile(phoneNumber);
        phoneIdentityRepository.findByAccountId(accountId).ifPresent(identity -> {
            if (!identity.getNormalizedPhoneNumber().equals(normalized)) {
                throw new IllegalStateException("Phone number changes require a separate recovery flow");
            }
        });
        enforceRequestLimits(accountId, normalized);

        String id = UUID.randomUUID().toString();
        String code = generateCode(secureRandom);
        long ttl = authProperties.getPhoneVerification().getCodeTtlSeconds();
        PhoneVerificationChallenge challenge = PhoneVerificationChallenge.builder()
                .id(id)
                .requestedAccountId(accountId)
                .normalizedPhoneNumber(normalized)
                .codeHash(hash(id, code))
                .expiresAt(LocalDateTime.now().plusSeconds(ttl))
                .build();
        challengeRepository.save(challenge);
        sender.sendVerificationCode(normalized, code);
        return new ChallengeStarted(
                id,
                ttl,
                authProperties.getPhoneVerification().getMinRequestIntervalSeconds()
        );
    }

    @Transactional(noRollbackFor = InvalidPhoneVerificationCodeException.class)
    public PhoneVerificationResult confirm(Long accountId, String challengeId, String code) {
        PhoneVerificationChallenge challenge = challengeRepository.findById(challengeId)
                .orElseThrow(() -> new IllegalArgumentException("Phone verification challenge not found"));
        if (!challenge.getRequestedAccountId().equals(accountId)) {
            throw new IllegalStateException("Phone verification challenge belongs to another account");
        }
        LocalDateTime now = LocalDateTime.now();
        if (challenge.getConsumedAt() != null || challenge.getVerifiedAt() != null) {
            throw new IllegalStateException("Phone verification challenge has already been used");
        }
        if (challenge.getExpiresAt().isBefore(now)) {
            throw new IllegalStateException("Phone verification code has expired");
        }
        if (challenge.getFailedAttempts() >= authProperties.getPhoneVerification().getMaxAttempts()) {
            throw new IllegalStateException("Phone verification attempts exceeded");
        }
        if (code == null || !MessageDigest.isEqual(
                challenge.getCodeHash().getBytes(StandardCharsets.US_ASCII),
                hash(challengeId, code.trim()).getBytes(StandardCharsets.US_ASCII))) {
            challenge.recordFailedAttempt();
            throw new InvalidPhoneVerificationCodeException();
        }

        challenge.markVerified(now);
        Account requested = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        VerifiedPhoneIdentity existing = phoneIdentityRepository
                .findByNormalizedPhoneNumber(challenge.getNormalizedPhoneNumber()).orElse(null);

        Account resolved;
        PhoneVerificationResolution resolution;
        if (existing == null || existing.getAccount().getId().equals(accountId)) {
            if (existing == null) {
                phoneIdentityRepository.save(VerifiedPhoneIdentity.builder()
                        .account(requested)
                        .normalizedPhoneNumber(challenge.getNormalizedPhoneNumber())
                        .verifiedAt(now)
                        .build());
            }
            resolved = requested;
            resolution = PhoneVerificationResolution.VERIFIED;
        } else {
            resolved = consolidatePendingAccount(requested, existing.getAccount());
            resolution = PhoneVerificationResolution.LINKED_EXISTING_ACCOUNT;
        }
        challenge.markConsumed(now);
        return new PhoneVerificationResult(resolution, resolved.getId(), resolved.getStatus(),
                resolved.getUserType(), jwtService.generateAccessToken(resolved.getId()),
                jwtService.generateRefreshToken(resolved.getId()));
    }

    private Account consolidatePendingAccount(Account source, Account target) {
        if (source.getStatus() != AccountStatus.PENDING_PROFILE || accountProfileRepository.existsById(source.getId())) {
            throw new IllegalStateException("Active accounts require a reviewed account merge");
        }
        if (target.getStatus() != AccountStatus.ACTIVE && target.getStatus() != AccountStatus.PENDING_PROFILE) {
            throw new IllegalStateException("Suspended or deleted accounts require account recovery");
        }
        if (target.getStatus() == AccountStatus.PENDING_PROFILE && accountProfileRepository.existsById(target.getId())) {
            throw new IllegalStateException("Inconsistent pending account requires review");
        }
        List<SocialIdentity> sourceIdentities = socialIdentityRepository.findAllByAccountId(source.getId());
        for (SocialIdentity identity : sourceIdentities) {
            if (socialIdentityRepository.existsByAccountIdAndProvider(target.getId(), identity.getProvider())) {
                throw new IllegalStateException("Existing account already has this login provider");
            }
            identity.reassignTo(target);
        }
        socialIdentityRepository.saveAll(sourceIdentities);
        socialIdentityRepository.flush();
        accountRepository.delete(source);
        return target;
    }

    public static String normalizeKoreanMobile(String value) {
        String digits = value == null ? "" : value.replaceAll("\\D", "");
        if (digits.startsWith("82")) digits = "0" + digits.substring(2);
        if (!digits.matches("010\\d{8}")) {
            throw new IllegalArgumentException("A valid Korean mobile number is required");
        }
        return "+82" + digits.substring(1);
    }

    private void enforceRequestLimits(Long accountId, String normalizedPhoneNumber) {
        FoundationAuthProperties.PhoneVerification properties = authProperties.getPhoneVerification();
        LocalDateTime now = LocalDateTime.now();

        int dailyLimit = properties.getMaxRequestsPerDay();
        LocalDateTime oneDayAgo = now.minusDays(1);
        if (challengeRepository.countByRequestedAccountIdAndCreatedAtAfter(accountId, oneDayAgo) >= dailyLimit
                || challengeRepository.countByNormalizedPhoneNumberAndCreatedAtAfter(normalizedPhoneNumber, oneDayAgo)
                >= dailyLimit) {
            throw new IllegalStateException("Phone verification is limited to " + dailyLimit + " requests per day");
        }

        int intervalSeconds = properties.getMinRequestIntervalSeconds();
        if (intervalSeconds > 0) {
            LocalDateTime intervalStart = now.minusSeconds(intervalSeconds);
            if (challengeRepository.countByRequestedAccountIdAndCreatedAtAfter(accountId, intervalStart) > 0
                    || challengeRepository.countByNormalizedPhoneNumberAndCreatedAtAfter(
                    normalizedPhoneNumber, intervalStart) > 0) {
                throw new IllegalStateException(
                        "Wait " + intervalSeconds + " seconds before requesting another verification code");
            }
        }
    }

    private String hash(String challengeId, String code) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String input = challengeId + ":" + code + ":" + authProperties.getPhoneVerification().getCodePepper();
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    /** Generates a six-digit OTP containing exactly four distinct digits. */
    static String generateCode(SecureRandom random) {
        List<Character> digits = new ArrayList<>(10);
        for (char digit = '0'; digit <= '9'; digit++) digits.add(digit);
        Collections.shuffle(digits, random);

        List<Character> code = new ArrayList<>(6);
        List<Character> pool = digits.subList(0, 4);
        code.addAll(pool);
        code.add(pool.get(random.nextInt(pool.size())));
        code.add(pool.get(random.nextInt(pool.size())));
        Collections.shuffle(code, random);

        StringBuilder result = new StringBuilder(6);
        code.forEach(result::append);
        return result.toString();
    }

    public record ChallengeStarted(String challengeId, long expiresInSeconds, int retryAfterSeconds) { }
}
