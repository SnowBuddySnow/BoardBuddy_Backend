# School verification email template

School verification email uses the selected Clean Blue design from
`output/email-auth-templates/01-clean-blue.html` and its accompanying `authentication.txt`.
Both are copied into the backend's packaged resources:

- `src/main/resources/mail/school-email-verification.html`
- `src/main/resources/mail/school-email-verification.txt`

Edit these resource files to change the email sent by a deployed backend. The design files outside
the backend repository are references and are not read at runtime.

`SmtpSchoolEmailVerificationSender` sends UTF-8 HTML and plain-text alternatives with the subject
`[보드버디] {schoolName} 이메일 인증 안내`. The existing verification service supplies all values:

| Placeholder | Value |
| --- | --- |
| `{{otp}}` | The six-digit code, preserved as a string including leading zeroes |
| `{{magic_link}}` | The activation URL for the same verification challenge |
| `{{expires_in_minutes}}` | The existing expiry display, seconds divided by 60 with a minimum of one minute |
| `{{recipient_email}}` | The actual recipient address |

HTML values are escaped for both text and quoted attributes. Plain-text values remain unchanged.
Replacement runs once so template-like characters inside a value are never interpreted again.
SMTP delivery and MIME preparation errors use the existing verification-unavailable error path.

Validation:

```bash
./gradlew test --tests '*SmtpSchoolEmailVerificationSenderTest' --tests '*SchoolEmailVerificationServiceTest' --console=plain
```

These tests serialize and reparse the actual MIME message, check both content alternatives, Korean
encoding, leading zeroes, URLs, expiry, escaping, and sender errors, and exercise existing code/link
verification. Delivery is mocked; actual inbox rendering and delivery require the configured SMTP
environment. The change does not activate SMTP or change the verification policy.
