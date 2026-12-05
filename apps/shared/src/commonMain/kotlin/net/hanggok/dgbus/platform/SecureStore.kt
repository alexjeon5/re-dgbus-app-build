package net.hanggok.dgbus.platform

/**
 * Small string key-value store for secrets (service token). iOS: Keychain, Android: Android
 * Keystore AES-GCM key wrapping a private SharedPreferences file, JVM: in memory (tests).
 *
 * [put] throws when the value could not be stored, so a login never reports success for a token
 * that is gone after the next launch. [get] returns null for an absent or unreadable value.
 */
expect class SecureStore(deps: PlatformDeps) {
    fun get(key: String): String?

    @Throws(Exception::class)
    fun put(key: String, value: String)

    fun remove(key: String)
}
