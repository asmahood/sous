package com.asmahood.sous.ai.chatgpt

/**
 * Scrubs anything token-, code- or account-like from a line before it is logged. Every log line
 * in this package goes through it; tokens are never logged on purpose either, this is the backstop.
 */
object Redact {
    private val rules = listOf(
        Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*") to "<jwt>",
        Regex("(?i)bearer\\s+\\S+") to "Bearer <redacted>",
        Regex(
            "(?i)\\b(code|access_token|refresh_token|id_token|id_token_hint|code_verifier|code_challenge|token|state|nonce|" +
                "client_id|ext_agent_host_id)=([^&\\s\"]+)",
        ) to "$1=<redacted>",
        Regex("(?i)\"(access_token|refresh_token|id_token|code|client_id|email|sub|account_id|user_id)\"\\s*:\\s*\"[^\"]*\"") to
            "\"$1\":\"<redacted>\"",
        Regex("oaiapp_[A-Za-z0-9_-]+") to "oaiapp_<redacted>",
        Regex("urn:uuid:[0-9a-fA-F-]+") to "urn:uuid:<redacted>",
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}") to "<email>",
        Regex("[A-Za-z0-9_-]{32,}") to "<redacted>",
    )

    operator fun invoke(s: String): String = rules.fold(s) { acc, (re, rep) -> re.replace(acc, rep) }
}
