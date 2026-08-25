package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailVerificationChallenge;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationSender;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationUnavailableException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SchoolEmailVerificationService {
    private final AccountRepository accountRepository;
    private final AccountProfileRepository profileRepository;
    private final SchoolEmailDomainRepository emailDomainRepository;
    private final SchoolEmailVerificationChallengeRepository challengeRepository;
    private final SchoolEmailVerificationSender sender;
    private final FoundationAuthProperties authProperties;
    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * Starts verification only when both the selected school and the delivery transport are configured.
     * Profile completion must remain successful when optional school-email delivery is unavailable.
     */
    @Transactional
    public Optional<ChallengeStarted> startIfConfigured(Long accountId) {
        VerificationClaim claim = requireStudentClaim(accountId);
        List<SchoolEmailDomain> domains = enabledDomains(claim.school());
        if (domains.isEmpty()
                || !sender.isConfigured()
                || claim.account().getUniversityVerificationStatus() == UniversityVerificationStatus.VERIFIED) {
            return Optional.empty();
        }
        return Optional.of(start(claim, domains));
    }

    @Transactional
    public ChallengeStarted start(Long accountId) {
        return start(accountId, null);
    }

    @Transactional
    public ChallengeStarted start(Long accountId, String emailOverride) {
        if (!sender.isConfigured()) {
            throw new SchoolEmailVerificationUnavailableException(
                    "School email verification sender is not configured");
        }
        VerificationClaim claim = requireStudentClaim(accountId);
        List<SchoolEmailDomain> domains = enabledDomains(claim.school());
        if (domains.isEmpty()) {
            throw new IllegalStateException("Student email verification is not configured for this school");
        }
        if (emailOverride != null && !emailOverride.isBlank()) {
            String normalizedEmail = normalizeAndValidateEmail(emailOverride, domains);
            claim.profile().updateEmail(normalizedEmail);
            claim.account().clearUniversityVerification();
            claim = new VerificationClaim(claim.account(), claim.profile(), claim.school(), normalizedEmail);
        } else if (claim.account().getUniversityVerificationStatus() == UniversityVerificationStatus.VERIFIED) {
            throw new IllegalStateException("Student account is already verified for this school");
        }
        return start(claim, domains);
    }

    @Transactional(noRollbackFor = InvalidSchoolEmailVerificationCodeException.class)
    public VerificationResult confirmCode(Long accountId, String challengeId, String code) {
        SchoolEmailVerificationChallenge challenge = challengeRepository.findById(challengeId)
                .orElseThrow(() -> new IllegalArgumentException("School email verification challenge not found"));
        if (!challenge.getAccount().getId().equals(accountId)) {
            throw new IllegalStateException("School email verification challenge belongs to another account");
        }
        validateUsable(challenge);
        int maxAttempts = authProperties.getSchoolEmailVerification().getMaxAttempts();
        if (challenge.getFailedAttempts() >= maxAttempts) {
            throw new IllegalStateException("School email verification attempts exceeded");
        }
        String suppliedHash = hash("code:" + challengeId + ":" + normalizeCode(code));
        if (!constantTimeEquals(challenge.getCodeHash(), suppliedHash)) {
            challenge.recordFailedAttempt();
            throw new InvalidSchoolEmailVerificationCodeException();
        }
        return complete(challenge);
    }

    @Transactional
    public VerificationResult activate(String token) {
        String normalizedToken = token == null ? "" : token.trim();
        if (normalizedToken.isEmpty()) {
            throw new IllegalArgumentException("Activation token is required");
        }
        SchoolEmailVerificationChallenge challenge = challengeRepository
                .findByTokenHash(hash("link:" + normalizedToken))
                .orElseThrow(() -> new IllegalArgumentException("School email activation link is invalid"));
        validateUsable(challenge);
        return complete(challenge);
    }

    @Transactional(readOnly = true)
    public VerificationStatus status(Long accountId) {
        VerificationClaim claim = requireStudentClaim(accountId);
        SchoolEmailVerificationChallenge latest = challengeRepository
                .findFirstByAccountIdOrderByCreatedAtDesc(accountId).orElse(null);
        boolean configured = !enabledDomains(claim.school()).isEmpty();
        boolean currentChallenge = latest != null
                && latest.getSchool().getId().equals(claim.school().getId())
                && latest.getEmail().equalsIgnoreCase(claim.email());
        return new VerificationStatus(
                claim.account().getUniversityVerificationStatus(),
                configured,
                sender.isConfigured(),
                claim.school().getName(),
                maskEmail(claim.email()),
                currentChallenge ? latest.getId() : null,
                currentChallenge ? latest.getExpiresAt() : null
        );
    }

    private ChallengeStarted start(VerificationClaim claim, List<SchoolEmailDomain> domains) {
        String email = normalizeAndValidateEmail(claim.email(), domains);
        enforceRequestLimits(claim.account().getId());

        String challengeId = UUID.randomUUID().toString();
        String code = "%06d".formatted(secureRandom.nextInt(1_000_000));
        byte[] tokenBytes = new byte[32];
        secureRandom.nextBytes(tokenBytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
        long ttl = authProperties.getSchoolEmailVerification().getProofTtlSeconds();
        LocalDateTime expiresAt = LocalDateTime.now().plusSeconds(ttl);

        SchoolEmailVerificationChallenge challenge = SchoolEmailVerificationChallenge.builder()
                .id(challengeId)
                .account(claim.account())
                .school(claim.school())
                .email(email)
                .codeHash(hash("code:" + challengeId + ":" + code))
                .tokenHash(hash("link:" + token))
                .expiresAt(expiresAt)
                .build();
        challengeRepository.save(challenge);

        String activationLink = activationLink(token);
        sender.send(email, claim.school().getName(), code, activationLink, ttl);
        claim.account().markUniversityVerificationPending();
        return new ChallengeStarted(challengeId, maskEmail(email), ttl,
                authProperties.getSchoolEmailVerification().getMinRequestIntervalSeconds(), expiresAt);
    }

    private VerificationResult complete(SchoolEmailVerificationChallenge challenge) {
        AccountProfile currentProfile = profileRepository.findByAccount(challenge.getAccount())
                .orElseThrow(() -> new IllegalStateException("Account profile not found"));
        if (challenge.getAccount().getUserType() != AccountType.KUSBF
                || currentProfile.getSchool() == null
                || !currentProfile.getSchool().getId().equals(challenge.getSchool().getId())
                || currentProfile.getEmail() == null
                || !currentProfile.getEmail().trim().equalsIgnoreCase(challenge.getEmail())) {
            throw new IllegalStateException("The student school or email changed after this verification was requested");
        }
        LocalDateTime now = LocalDateTime.now();
        challenge.markVerified(now);
        challenge.getAccount().markUniversityVerified();
        return new VerificationResult(challenge.getAccount().getId(), challenge.getSchool().getName(),
                maskEmail(challenge.getEmail()), UniversityVerificationStatus.VERIFIED, now);
    }

    private VerificationClaim requireStudentClaim(Long accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        if (account.getUserType() != AccountType.KUSBF) {
            throw new IllegalStateException("Only student accounts can request school email verification");
        }
        AccountProfile profile = profileRepository.findByAccount(account)
                .orElseThrow(() -> new IllegalStateException("Account profile not found"));
        if (profile.getSchool() == null) {
            throw new IllegalStateException("Student profile does not have a school");
        }
        return new VerificationClaim(account, profile, profile.getSchool(), profile.getEmail());
    }

    private List<SchoolEmailDomain> enabledDomains(School school) {
        return emailDomainRepository.findAllBySchoolAndVerificationEnabledTrueOrderByDomainAsc(school);
    }

    private String normalizeAndValidateEmail(String rawEmail, List<SchoolEmailDomain> domains) {
        if (rawEmail == null || rawEmail.isBlank()) {
            throw new IllegalArgumentException("A school email address is required for student verification");
        }
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        int at = email.lastIndexOf('@');
        if (at <= 0 || at == email.length() - 1) {
            throw new IllegalArgumentException("A valid school email address is required");
        }
        String domain;
        try {
            domain = IDN.toASCII(email.substring(at + 1));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("A valid school email address is required");
        }
        boolean allowed = domains.stream().map(SchoolEmailDomain::getDomain)
                .map(value -> value.toLowerCase(Locale.ROOT))
                .anyMatch(value -> domain.equals(value) || domain.endsWith("." + value));
        if (!allowed) {
            throw new IllegalArgumentException("Email address does not match the selected school's domain");
        }
        return email;
    }

    private void validateUsable(SchoolEmailVerificationChallenge challenge) {
        if (challenge.getConsumedAt() != null || challenge.getVerifiedAt() != null) {
            throw new IllegalStateException("School email verification challenge has already been used");
        }
        if (challenge.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new IllegalStateException("School email verification challenge has expired");
        }
    }

    private void enforceRequestLimits(Long accountId) {
        FoundationAuthProperties.SchoolEmailVerification settings = authProperties.getSchoolEmailVerification();
        LocalDateTime now = LocalDateTime.now();
        long daily = challengeRepository.countByAccountIdAndCreatedAtAfter(accountId, now.minusDays(1));
        if (daily >= settings.getMaxRequestsPerDay()) {
            throw new IllegalStateException("School email verification is limited to "
                    + settings.getMaxRequestsPerDay() + " requests per day");
        }
        challengeRepository.findFirstByAccountIdOrderByCreatedAtDesc(accountId).ifPresent(latest -> {
            LocalDateTime retryAt = latest.getCreatedAt().plusSeconds(settings.getMinRequestIntervalSeconds());
            if (retryAt.isAfter(now)) {
                long wait = Math.max(1, java.time.Duration.between(now, retryAt).toSeconds());
                throw new IllegalStateException("Wait " + wait + " seconds before requesting another verification email");
            }
        });
    }

    private String activationLink(String token) {
        String base = authProperties.getSchoolEmailVerification().getFrontendBaseUrl();
        base = base == null || base.isBlank() ? "http://localhost:5173" : base.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/?view=student_verification&token=" + token;
    }

    private String normalizeCode(String code) {
        return code == null ? "" : code.trim();
    }

    private String hash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String pepper = authProperties.getSchoolEmailVerification().getProofPepper();
            digest.update(pepper.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) ':');
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                actual.getBytes(StandardCharsets.US_ASCII));
    }

    private String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "";
        int at = email.indexOf('@');
        String local = email.substring(0, at);
        String visible = local.substring(0, Math.min(2, local.length()));
        return visible + "***" + email.substring(at);
    }

    private record VerificationClaim(Account account, AccountProfile profile, School school, String email) { }

    public record ChallengeStarted(
            String challengeId,
            String maskedEmail,
            long expiresInSeconds,
            int retryAfterSeconds,
            LocalDateTime expiresAt
    ) { }

    public record VerificationResult(
            Long accountId,
            String schoolName,
            String maskedEmail,
            UniversityVerificationStatus status,
            LocalDateTime verifiedAt
    ) { }

    public record VerificationStatus(
            UniversityVerificationStatus status,
            boolean configured,
            boolean deliveryAvailable,
            String schoolName,
            String maskedEmail,
            String challengeId,
            LocalDateTime expiresAt
    ) { }
}
