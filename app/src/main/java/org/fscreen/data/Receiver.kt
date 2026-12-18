package org.fscreen.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * A cast receiver the user can reach. For FCast v4 receivers [fingerprint] is the
 * pinned SHA-256 of the receiver certificate's SubjectPublicKeyInfo; for older
 * receivers (Kodi) it is null and the connection is plaintext.
 */
data class Receiver(
    val id: String,
    val name: String,
    val address: String,
    val port: Int = 46899,
    val protocol: Int = 0,
    val fingerprint: String? = null,
    val manual: Boolean = false,
    val customName: String? = null,
) {
    val displayAddress: String
        get() = if (port == 46899) address else "$address:$port"

    val label: String
        get() = customName?.takeIf { it.isNotBlank() }
            ?: name.takeIf { it.isNotBlank() && it != address }
            ?: address

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("address", address)
        put("port", port)
        put("protocol", protocol)
        put("manual", manual)
        fingerprint?.let { put("fingerprint", it) }
        customName?.let { put("customName", it) }
    }

    companion object {
        fun fromJson(obj: JSONObject): Receiver? {
            val address = obj.optString("address")
            if (address.isBlank()) return null
            val name = obj.optString("name", address)
            val fingerprint = obj.optString("fingerprint").takeIf { it.isNotBlank() }
            return Receiver(
                id = obj.optString("id", idFor(name, address, fingerprint)),
                name = name,
                address = address,
                port = obj.optInt("port", 46899),
                protocol = obj.optInt("protocol", 0),
                fingerprint = fingerprint,
                manual = obj.optBoolean("manual", false),
                customName = obj.optString("customName").takeIf { it.isNotBlank() },
            )
        }

        fun idFor(name: String, address: String, fingerprint: String?): String =
            if (fingerprint != null) "fp:$fingerprint" else "name:$name"

        fun encodeList(list: List<Receiver>): String {
            val array = JSONArray()
            list.forEach { array.put(it.toJson()) }
            return array.toString()
        }

        fun decodeList(raw: String?): List<Receiver> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { i ->
                    array.optJSONObject(i)?.let(::fromJson)
                }
            }.getOrDefault(emptyList())
        }
    }
}
