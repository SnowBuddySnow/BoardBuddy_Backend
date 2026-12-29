package com.boardbuddy.boardbuddyserver.account.infrastructure

import jakarta.mail.MessagingException
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.io.ClassPathResource
import org.springframework.mail.MailException
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.stereotype.Component
import org.springframework.web.util.HtmlUtils

@Component
@ConditionalOnProperty(prefix = "boardbuddy.auth.school-email-verification.smtp", name = ["enabled"], havingValue = "true")
class SmtpSchoolEmailVerificationSender(
    private val mailSender: JavaMailSender,
    private val properties: FoundationAuthProperties
) : SchoolEmailVerificationSender {

    private val log = LoggerFactory.getLogger(javaClass)
    private val htmlTemplate = loadTemplate("school-email-verification.html")
    private val textTemplate = loadTemplate("school-email-verification.txt")

    override fun send(
        email: String,
        schoolName: String,
        code: String,
        activationLink: String,
        expiresInSeconds: Long
    ) {
        val values = mapOf(
            "otp" to code,
            "magic_link" to activationLink,
            "expires_in_minutes" to maxOf(1, expiresInSeconds / 60).toString(),
            "recipient_email" to email
        )
        try {
            val message = mailSender.createMimeMessage()
            MimeMessageHelper(message, true, Charsets.UTF_8.name()).apply {
                setFrom(properties.schoolEmailVerification.smtp.fromAddress)
                setTo(email)
                setSubject("[보드버디] $schoolName 이메일 인증 안내")
                setText(
                    render(textTemplate, values),
                    render(htmlTemplate, values.mapValues { HtmlUtils.htmlEscape(it.value, Charsets.UTF_8.name()) })
                )
            }
            mailSender.send(message)
        } catch (ex: MailException) {
            // Only the type: the message of a refused delivery can contain the recipient's address.
            log.warn("School verification email could not be sent: {}", ex.javaClass.simpleName)
            throw SchoolEmailVerificationUnavailableException("School verification email could not be sent", ex)
        } catch (ex: MessagingException) {
            throw SchoolEmailVerificationUnavailableException("School verification email could not be prepared", ex)
        }
    }

    private fun loadTemplate(name: String): String =
        ClassPathResource("mail/$name").inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun render(template: String, values: Map<String, String>): String =
        TEMPLATE_VARIABLE.replace(template) { values.getValue(it.groupValues[1]) }

    companion object {
        private val TEMPLATE_VARIABLE = Regex("\\{\\{([a-z_]+)}}")
    }
}
