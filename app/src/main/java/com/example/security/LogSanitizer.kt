package com.example.security

import java.util.concurrent.CopyOnWriteArraySet

/**
 * Layer 10: Redacts credentials, tokens, auth headers, baseline real IP, cookies,
 * X-Requested-With, JA3/JA4 fingerprints, rotation URLs, and owner metadata from logs.
 */
object LogSanitizer {
    private val dynamicSecrets = CopyOnWriteArraySet<String>()

    private val authHeaderRegex = Regex(
        """(?i)(authorization|proxy-authorization|cookie|set-cookie|x-requested-with|token|api[-_]?key|password|passwd|secret)\s*[:=]\s*[^\s,;]+"""
    )
    private val urlCredsRegex = Regex("""(https?|socks5h?)://[^/\s:@]+:[^/\s@]+@""", RegexOption.IGNORE_CASE)
    private val queryTokenRegex = Regex("""(?i)([?&](?:token|key|api_key|secret|pass|password|auth|rotation_key|sig)=)[^&\s]+""")
    private val jaRegex = Regex("""(?i)\bja[34][s+]?\s*[:=]\s*[a-zA-Z0-9_.-]+""")
    private val emailRegex = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val sensitiveNames = listOf("Rajuyan Ahmed Saikot", "saikotahmed")

    fun registerSecret(secret: String?) {
        val clean = secret?.trim().orEmpty()
        if (clean.length >= 4) {
            dynamicSecrets.add(clean)
        }
    }

    fun clearDynamicSecrets() {
        dynamicSecrets.clear()
    }

    fun sanitize(input: String?): String {
        val initial = input?.takeIf { it.isNotBlank() } ?: return ""
        var out: String = initial
        out = urlCredsRegex.replace(out, "$1://[REDACTED]:[REDACTED]@")
        out = queryTokenRegex.replace(out, "$1[REDACTED]")
        out = authHeaderRegex.replace(out) { m ->
            val key = m.groupValues.getOrNull(1) ?: "SECRET"
            "$key: [REDACTED]"
        }
        out = jaRegex.replace(out, "JA_FP=[REDACTED]")
        out = emailRegex.replace(out, "[REDACTED_EMAIL]")
        for (name in sensitiveNames) {
            out = out.replace(name, "[OWNER]", ignoreCase = true)
        }
        for (secret in dynamicSecrets) {
            if (secret.isNotEmpty() && out.contains(secret)) {
                out = out.replace(secret, "[REDACTED]")
            }
        }
        return out
    }
}
