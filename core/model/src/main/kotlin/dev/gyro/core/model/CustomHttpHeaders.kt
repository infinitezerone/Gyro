package dev.gyro.core.model

/** Multi-line `Name: value` HTTP header parser and validator. */
object CustomHttpHeaders {

    enum class ValidationError {
        INVALID_FORMAT,
    }

    fun parse(raw: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for (line in raw.lineSequence()) {
            val trimmed = line.replace("\r", "").trim()
            if (trimmed.isEmpty()) continue
            val colon = trimmed.indexOf(':')
            if (colon <= 0) continue
            val key = trimmed.substring(0, colon).trim()
            val value = trimmed.substring(colon + 1).trim()
            if (key.isNotEmpty() && value.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    fun validate(raw: String): ValidationError? {
        for (line in raw.lineSequence()) {
            val trimmed = line.replace("\r", "").trim()
            if (trimmed.isEmpty()) continue
            val colon = trimmed.indexOf(':')
            if (colon <= 0) return ValidationError.INVALID_FORMAT
            val key = trimmed.substring(0, colon).trim()
            val value = trimmed.substring(colon + 1).trim()
            if (key.isEmpty() || value.isEmpty()) return ValidationError.INVALID_FORMAT
        }
        return null
    }

    fun serialize(headers: Map<String, String>): String =
        headers.entries
            .asSequence()
            .mapNotNull { (rawKey, rawValue) ->
                val key = rawKey.replace("\r", "").replace("\n", "").trim()
                val value = rawValue.replace("\r", "").replace("\n", "").trim()
                if (key.isNotEmpty() && value.isNotEmpty()) "$key: $value" else null
            }
            .joinToString("\n")
}
