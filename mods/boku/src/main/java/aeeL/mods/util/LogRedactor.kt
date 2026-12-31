package aeeL.mods.util

import java.util.regex.Matcher
import java.util.regex.Pattern

/** Removes secrets and personal data before a line reaches the file. */
internal object LogRedactor {

    private val AUTH_HEADER = Pattern.compile(
        "(?i)(\\bauthorization\\b\\s*[:=]\\s*)(?:(?:Bearer|Basic)\\s+)?[^\\s,;]+"
    )
    private val KEY_VALUE = Pattern.compile(
        (
            "(?i)(\\b(?:access[_-]?token|refresh[_-]?token|token|password|passwd|pwd|secret|" +
                "client[_-]?secret|api[_-]?key|apikey|cookie|session[_-]?id)\\b\\s*[:=]\\s*)" +
                "([^\\s,;]+)"
            )
    )
    private val AUTH_SCHEME = Pattern.compile(
        "(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]+"
    )
    private val EMAIL = Pattern.compile(
        "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"
    )
    private val PHONE = Pattern.compile(
        "(?<![\\w+])\\+?\\d(?:[\\d -]{7,}\\d)(?![\\w])"
    )

    fun redact(text: String?): String? {
        if (text.isNullOrEmpty()) {
            return text
        }
        var out = replace(AUTH_HEADER, text, "\$1[redacted]")
        out = replace(KEY_VALUE, out, "\$1[redacted]")
        out = replace(AUTH_SCHEME, out, "\$1 [redacted]")
        out = replace(EMAIL, out, "[redacted-email]")
        out = replace(PHONE, out, "[redacted-phone]")
        return out
    }

    private fun replace(pattern: Pattern, text: String, replacement: String): String {
        val matcher = pattern.matcher(text)
        if (!matcher.find()) {
            return text
        }
        val out = StringBuffer(text.length)
        do {
            matcher.appendReplacement(
                out,
                Matcher.quoteReplacement(expand(pattern, matcher, replacement))
            )
        } while (matcher.find())
        matcher.appendTail(out)
        return out.toString()
    }

    private fun expand(pattern: Pattern, matcher: Matcher, replacement: String): String {
        if (pattern === KEY_VALUE || pattern === AUTH_HEADER) {
            return matcher.group(1) + "[redacted]"
        }
        if (pattern === AUTH_SCHEME) {
            return matcher.group(1) + " [redacted]"
        }
        return replacement
    }
}
