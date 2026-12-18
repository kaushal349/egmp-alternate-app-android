package com.bluewink.android.utils

object ErrorMessages {
    private val patterns: List<Pair<Regex, String>> = listOf(
        Regex("exceeded.*daily.*limit|daily.*remote.*limit", RegexOption.IGNORE_CASE) to
            "Hyundai daily remote wake limit reached (resets automatically within 24h). Offline GPS, Parking, and Trip features still work!",
        Regex("unable to resolve host|failed to connect|network|unreachable", RegexOption.IGNORE_CASE) to
            "Unable to reach server. Check your internet connection.",
        Regex("timeout|timed out", RegexOption.IGNORE_CASE) to
            "Request timed out. Please try again.",
        Regex("login failed|authentication|auth.*fail|invalid.*credentials|401", RegexOption.IGNORE_CASE) to
            "Authentication failed. Please check your credentials.",
        Regex("no vehicle found", RegexOption.IGNORE_CASE) to
            "No vehicle found on your account.",
        Regex("no vehicle selected", RegexOption.IGNORE_CASE) to
            "Please select a vehicle first.",
        Regex("failed to send", RegexOption.IGNORE_CASE) to
            "Command could not be sent. Please try again.",
        Regex("failed to retrieve", RegexOption.IGNORE_CASE) to
            "Could not retrieve vehicle data. Please try again.",
    )

    fun friendly(error: Throwable): String {
        val msg = error.message?.trim().orEmpty()
        if (Regex("exceeded.*daily.*limit|daily.*remote.*limit", RegexOption.IGNORE_CASE).containsMatchIn(msg)) {
            return "Hyundai daily remote wake limit reached (resets automatically within 24h). Offline GPS, Parking, and Trip features still work!"
        }
        // Keep concise, safe HTTP diagnostics for retrieve/send failures so issues are actionable
        if ((msg.startsWith("Failed to retrieve ", ignoreCase = true) ||
                msg.startsWith("Failed to send ", ignoreCase = true)) &&
            msg.length < 140 &&
            !msg.contains('{') &&
            !msg.contains("http://") &&
            !msg.contains("https://")
        ) {
            return msg
        }
        for ((regex, friendly) in patterns) {
            if (regex.containsMatchIn(msg)) return friendly
        }
        if (msg.isNotEmpty() && msg.length < 90 && !msg.contains('{') && !msg.contains("http")) {
            return msg
        }
        return "Something went wrong. Please try again."
    }
}
