package com.mycodex.mobile.coding

import org.json.JSONObject

/**
 * The text at [key], or null when it is missing, JSON null or blank.
 *
 * Android's org.json `optString` turns an explicit JSON null into the text "null", so host payloads must be read
 * through this helper wherever a value is displayed or used as a fallback. The `isNull` check catches those nulls
 * before `optString` runs; a real string "null" sent by the host is kept as it is.
 */
internal fun JSONObject.optionalString(key: String): String? {
    if (!has(key) || isNull(key)) {
        return null
    }

    return optString(key).takeUnless { it.isBlank() }
}
