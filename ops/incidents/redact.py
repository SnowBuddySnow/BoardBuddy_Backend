"""Small deterministic redaction policy shared by evidence and incident reports."""
import ipaddress
import re

SENSITIVE_KEY = re.compile(
    r'(?i)["\']?(?:authorization|cookie|set-cookie|password|passwd|secret|token|access_token|refresh_token|'
    r'client_secret|email|phone|mobile|user(?:_?id)?|account(?:_?id)?|session|ip(?:_?address)?)["\']?'
    r'\s*[:=]\s*(?:"[^"]*"|\x27[^\x27]*\x27|[^\s,;}]+)'
)
AUTH_HEADER = re.compile(r"(?i)\b(?:authorization|proxy-authorization)\s*[:=]\s*(?:bearer|basic)\s+[^\s,;]+")
BEARER = re.compile(r"(?i)\b(?:bearer|basic)\s+[a-z0-9._~+/-]+=*")
JWT = re.compile(r"\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b")
EMAIL = re.compile(r"\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b", re.I)
PHONE = re.compile(r"(?<!\w)(?:\+?\d[\d ()-]{7,}\d)(?!\w)")
URL_QUERY = re.compile(r"(?i)(https?://[^\s?]+)\?[^\s#]*")
IPV4 = re.compile(r"\b(?:\d{1,3}\.){3}\d{1,3}\b")
IPV6 = re.compile(r"\b(?:[a-f0-9]{0,4}:){2,7}[a-f0-9]{0,4}\b", re.I)


def _mask_ip(match):
    try:
        address = ipaddress.ip_address(match.group())
    except ValueError:
        return match.group()
    return "[REDACTED_IP]" if not address.is_private else "[PRIVATE_IP]"


def redact_text(value):
    value = AUTH_HEADER.sub("Authorization: [REDACTED_CREDENTIAL]", value)
    value = SENSITIVE_KEY.sub("[REDACTED_FIELD]", value)
    value = BEARER.sub("[REDACTED_CREDENTIAL]", value)
    value = JWT.sub("[REDACTED_TOKEN]", value)
    value = EMAIL.sub("[REDACTED_EMAIL]", value)
    value = PHONE.sub("[REDACTED_PHONE]", value)
    value = URL_QUERY.sub(r"\1?[REDACTED_QUERY]", value)
    value = IPV4.sub(_mask_ip, value)
    value = IPV6.sub("[REDACTED_IP]", value)
    return value


def safe_log_line(raw, max_bytes=4096):
    value = redact_text(str(raw)).replace("\x00", "[NUL]")
    encoded = value.encode("utf-8")
    if len(encoded) > max_bytes:
        encoded = encoded[:max_bytes]
        while True:
            try:
                value = encoded.decode("utf-8")
                break
            except UnicodeDecodeError:
                encoded = encoded[:-1]
        value += " [TRUNCATED]"
    return value
