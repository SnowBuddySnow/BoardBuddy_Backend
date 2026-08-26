package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.mail.MailException
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(prefix = "boardbuddy.auth.school-email-verification.smtp", name = ["enabled"], havingValue = "true")
class SmtpSchoolEmailVerificationSender(
    private val mailSender: JavaMailSender,
    private val properties: FoundationAuthProperties
) : SchoolEmailVerificationSender {

    override fun send(
        email: String,
        schoolName: String,
        code: String,
        activationLink: String,
        expiresInSeconds: Long
    ) {
        val message = SimpleMailMessage()
        message.from = properties.schoolEmailVerification.smtp.fromAddress
        message.setTo(email)
        message.subject = "[BoardBuddy] $schoolName student verification"
        message.text = """
            Verify your $schoolName student account using either method below.

            6-digit code: $code

            Activation link: $activationLink

            Both proofs expire in ${Math.max(1, expiresInSeconds / 60)} minutes. If you did not request this, ignore this email.
        """.trimIndent()
        try {
            mailSender.send(message)
        } catch (ex: MailException) {
            throw SchoolEmailVerificationUnavailableException("School verification email could not be sent", ex)
        }
    }
}
