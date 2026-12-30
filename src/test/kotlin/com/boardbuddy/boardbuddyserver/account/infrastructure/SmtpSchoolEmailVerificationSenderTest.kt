package com.boardbuddy.boardbuddyserver.account.infrastructure

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import jakarta.mail.Address
import jakarta.mail.MessagingException
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.never
import org.mockito.kotlin.same
import org.mockito.kotlin.spy
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.slf4j.LoggerFactory
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSender
import java.io.ByteArrayOutputStream
import java.util.Properties

@ExtendWith(MockitoExtension::class)
class SmtpSchoolEmailVerificationSenderTest {
    @Mock lateinit var mailSender: JavaMailSender
    private lateinit var message: MimeMessage
    private lateinit var sender: SmtpSchoolEmailVerificationSender
    private val email = "student@university.ac.kr"
    private val link = "https://boardbuddy.example/?view=student_verification&token=test-token"

    @BeforeEach
    fun setUp() {
        message = MimeMessage(Session.getInstance(Properties()))
        whenever(mailSender.createMimeMessage()).thenReturn(message)
        val properties = FoundationAuthProperties().apply {
            schoolEmailVerification.smtp.fromAddress = "no-reply@boardbuddy.example"
        }
        sender = SmtpSchoolEmailVerificationSender(mailSender, properties)
    }

    @Test
    fun sendsCleanBlueHtmlAndPlainTextAlternativesWithActualVerificationValues() {
        sender.send(email, "한국대학교", "012345", link, 900)

        verify(mailSender).send(same(message))
        val received = roundTrip()
        assertThat(received.subject).isEqualTo("[보드버디] 한국대학교 이메일 인증 안내")
        assertThat(received.from.map { it.toString() }).containsExactly("no-reply@boardbuddy.example")
        assertThat(received.allRecipients.map { it.toString() }).containsExactly(email)
        val alternatives = findParts(received).associateBy { it.contentType.substringBefore(';') }
        assertThat(alternatives.keys).containsExactlyInAnyOrder("text/plain", "text/html")
        assertThat(alternatives.values).allSatisfy {
            assertThat(it.contentType).containsIgnoringCase("charset=UTF-8")
        }
        val html = alternatives.getValue("text/html").content as String
        assertThat(html).contains("이메일 인증을<br>완료해 주세요.", "#2369df", "012345", "유효시간 15분", email)
        assertThat(html).contains("href=\"https://boardbuddy.example/?view=student_verification&amp;token=test-token\"")
        assertThat(html).doesNotContain("{{", "}}")
        val text = alternatives.getValue("text/plain").content as String
        assertThat(text).contains("인증번호: 012345", link, "15분", "받는 주소: $email")
        assertThat(text).doesNotContain("<html", "&amp;", "{{", "}}")
    }

    @Test
    fun escapesDynamicHtmlAttributesAndTextButPreservesPlainText() {
        val recipient = "student+tag&notes@university.ac.kr"
        val specialLink = "$link&next=\"<script>alert('x')</script>"
        sender.send(recipient, "한국대학교", "012345", specialLink, 900)

        val parts = findParts(roundTrip())
        val html = parts.single { it.isMimeType("text/html") }.content as String
        assertThat(html).contains("&amp;next=&quot;&lt;script&gt;", "student+tag&amp;notes@university.ac.kr")
        assertThat(html).doesNotContain("<script>", "next=\"<script>")
        val text = parts.single { it.isMimeType("text/plain") }.content as String
        assertThat(text).contains(specialLink, recipient)
    }

    @Test
    fun valuesContainingTemplateSyntaxAreNotRenderedAgain() {
        sender.send(email, "한국대학교", "012345", "$link&literal={{otp}}", 900)

        val parts = findParts(roundTrip())
        assertThat(parts.single { it.isMimeType("text/html") }.content as String).contains("&amp;literal={{otp}}")
        assertThat(parts.single { it.isMimeType("text/plain") }.content as String).contains("&literal={{otp}}")
    }

    @ParameterizedTest
    @CsvSource("59, 1", "900, 15", "1800, 30")
    fun usesConfiguredExpiryInBothAlternatives(seconds: Long, minutes: String) {
        sender.send(email, "한국대학교", "012345", link, seconds)

        val parts = findParts(roundTrip())
        assertThat(parts.single { it.isMimeType("text/html") }.content as String).contains("유효시간 ${minutes}분")
        assertThat(parts.single { it.isMimeType("text/plain") }.content as String).contains("${minutes}분 동안")
    }

    @Test
    fun deliveryFailureUsesTheExistingUnavailableErrorAndIsLoggedWithoutTheRecipient() {
        val cause = MailSendException("Synthetic SMTP failure for $email")
        doThrow(cause).whenever(mailSender).send(any<MimeMessage>())
        val logger = LoggerFactory.getLogger(SmtpSchoolEmailVerificationSender::class.java) as Logger
        val logs = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(logs)

        try {
            assertThatThrownBy { sender.send(email, "한국대학교", "012345", link, 900) }
                .isInstanceOf(SchoolEmailVerificationUnavailableException::class.java)
                .hasMessage("School verification email could not be sent")
                .hasCause(cause)
        } finally {
            logger.detachAppender(logs)
        }

        val warning = logs.list.single()
        assertThat(warning.level).isEqualTo(Level.WARN)
        assertThat(warning.formattedMessage)
            .isEqualTo("School verification email could not be sent: org.springframework.mail.MailSendException")
        assertThat(warning.throwableProxy).isNull()
    }

    @Test
    fun messagePreparationFailureUsesTheExistingUnavailableError() {
        val brokenMessage = spy(message)
        val cause = MessagingException("Synthetic MIME preparation failure")
        whenever(mailSender.createMimeMessage()).thenReturn(brokenMessage)
        doThrow(cause).whenever(brokenMessage).setFrom(any<Address>())

        assertThatThrownBy { sender.send(email, "한국대학교", "012345", link, 900) }
            .isInstanceOf(SchoolEmailVerificationUnavailableException::class.java)
            .hasMessage("School verification email could not be prepared")
            .hasCause(cause)
        verify(mailSender, never()).send(any<MimeMessage>())
    }

    private fun roundTrip(): MimeMessage {
        message.saveChanges()
        val bytes = ByteArrayOutputStream().apply { message.writeTo(this) }.toByteArray()
        return MimeMessage(Session.getInstance(Properties()), bytes.inputStream())
    }

    private fun findParts(part: Part): List<Part> {
        if (!part.isMimeType("multipart/*")) return listOf(part)
        val content = part.content as Multipart
        return (0 until content.count).flatMap { findParts(content.getBodyPart(it)) }
    }
}
