package net.hanggok.dgbus.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreFoundation.__CFData
import platform.Foundation.NSUserDefaults
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlock
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/**
 * Keychain generic passwords, service `net.hanggok.dgbus`, available after the first unlock.
 * Keychain items survive an app uninstall, so the first launch after an install clears this
 * app's items (a `UserDefaults` flag, which is removed with the app, tells the two apart).
 */
@OptIn(ExperimentalForeignApi::class)
actual class SecureStore actual constructor(deps: PlatformDeps) {

    init {
        clearAfterReinstall()
    }

    actual fun get(key: String): String? = memScoped {
        val query = newQuery(key)
        CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        if (status != errSecSuccess) return@memScoped null
        val data: CFDataRef = result.value?.reinterpret<__CFData>() ?: return@memScoped null
        try {
            val length = CFDataGetLength(data).toInt()
            if (length == 0) "" else CFDataGetBytePtr(data)?.readBytes(length)?.decodeToString()
        } finally {
            CFRelease(data)
        }
    }

    /** Updates the item, or adds it when there is none; throws when the Keychain refuses. */
    @Throws(Exception::class)
    actual fun put(key: String, value: String) {
        val bytes = value.encodeToByteArray()
        // addressOf(0) needs an element, an empty value is sent as a zero-length CFData.
        val buffer = if (bytes.isEmpty()) ByteArray(1) else bytes
        val data = buffer.usePinned { pinned ->
            CFDataCreate(null, pinned.addressOf(0).reinterpret<UByteVar>(), bytes.size.convert())
        } ?: throw IllegalStateException("Keychain write failed: could not create the value")
        val query = newQuery(key)
        val changes = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        try {
            CFDictionaryAddValue(changes, kSecValueData, data)
            CFDictionaryAddValue(changes, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlock)
            var status = SecItemUpdate(query, changes)
            if (status == errSecItemNotFound) {
                CFDictionaryAddValue(query, kSecValueData, data)
                CFDictionaryAddValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlock)
                status = SecItemAdd(query, null)
            }
            if (status != errSecSuccess) throw IllegalStateException("Keychain write failed: $status")
        } finally {
            CFRelease(changes)
            CFRelease(query)
            CFRelease(data)
        }
    }

    actual fun remove(key: String) {
        val query = newQuery(key)
        SecItemDelete(query)
        CFRelease(query)
    }

    /** Deletes every item of this app's service the first time the app runs after an install. */
    private fun clearAfterReinstall() {
        val defaults = NSUserDefaults.standardUserDefaults
        if (defaults.boolForKey(INSTALL_FLAG)) return
        val query = newQuery(null)
        SecItemDelete(query)
        CFRelease(query)
        defaults.setBool(true, forKey = INSTALL_FLAG)
    }

    /** `{class: generic password, service, account: key}` (no account when [key] is null); the caller releases it. */
    private fun newQuery(key: String?): CFMutableDictionaryRef? {
        val query = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        val service = CFStringCreateWithCString(null, SERVICE, kCFStringEncodingUTF8)
        CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(query, kSecAttrService, service)
        // The dictionary retains the strings (kCFTypeDictionaryValueCallBacks).
        CFRelease(service)
        if (key != null) {
            val account = CFStringCreateWithCString(null, key, kCFStringEncodingUTF8)
            CFDictionaryAddValue(query, kSecAttrAccount, account)
            CFRelease(account)
        }
        return query
    }

    private companion object {
        const val SERVICE = "net.hanggok.dgbus"
        const val INSTALL_FLAG = "net.hanggok.dgbus.secure.installed"
    }
}
