package com.boardbuddy.boardbuddyserver.account.infrastructure;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "boardbuddy.auth.school-email-verification.smtp", name = "enabled", havingValue = "true")
public class SmtpSchoolEmailVerificationSender implements SchoolEmailVerificationSender {
    private final JavaMailSender mailSender;
    private final FoundationAuthProperties properties;

    @Override
    public void send(String email, String schoolName, String code, String activationLink, long expiresInSeconds) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.getSchoolEmailVerification().getSmtp().getFromAddress());
        message.setTo(email);
        message.setSubject("[BoardBuddy] " + schoolName + " student verification");
        message.setText("Verify your " + schoolName + " student account using either method below.\n\n"
                + "6-digit code: " + code + "\n\n"
                + "Activation link: " + activationLink + "\n\n"
                + "Both proofs expire in " + Math.max(1, expiresInSeconds / 60) + " minutes. "
                + "If you did not request this, ignore this email.");
        try {
            mailSender.send(message);
        } catch (MailException ex) {
            throw new SchoolEmailVerificationUnavailableException(
                    "School verification email could not be sent", ex);
        }
    }
}
