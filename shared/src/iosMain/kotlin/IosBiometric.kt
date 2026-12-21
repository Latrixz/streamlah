package com.streamlah

import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.CoreFoundation.*
import platform.Foundation.*
import platform.LocalAuthentication.*
import platform.Security.*

/**
 * An iPhone's Face ID or Touch ID: LocalAuthentication's prompt, and a space's key in the Keychain that only it gives back
 * (any face or finger set up, later ones too, as the owner chose; this device's alone, never in an iCloud backup).
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal object IosBiometric {
    private const val SERVICE = "StreamLah biometric"

    fun kind(): Biometric? {
        val c = LAContext()
        if (!c.canEvaluatePolicy(LAPolicyDeviceOwnerAuthenticationWithBiometrics, null)) return null
        val k = if (c.biometryType == LABiometryTypeTouchID) BioKind.TouchId else BioKind.FaceId
        return Biometric(k, k)
    }

    /** The prompt on [c]: true where it was the person's. No passcode to fall back on: the app's own PIN is that. */
    private suspend fun evaluate(c: LAContext, title: String, back: String): Boolean = suspendCancellableCoroutine { k ->
        c.localizedFallbackTitle = ""; c.localizedCancelTitle = back
        c.evaluatePolicy(LAPolicyDeviceOwnerAuthenticationWithBiometrics, title) { ok, _ -> if (k.isActive) k.resumeWith(Result.success(ok)) }
        k.invokeOnCancellation { c.invalidate() }
    }

    suspend fun ask(title: String, back: String) = kind() != null && evaluate(LAContext(), title, back)

    /**
     * The Keychain's question, made as CoreFoundation's own dictionary: one made of a Kotlin map came with its yes and its
     * LAContext as Kotlin's, and SecItemCopyMatching answered -50 (a wrong parameter). [more]'s values are CF references,
     * each given up here once the dictionary holds it.
     */
    private fun query(name: String, vararg more: Pair<CFStringRef?, CFTypeRef?>): CFDictionaryRef? {
        val d = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionarySetValue(d, kSecClass, kSecClassGenericPassword)
        val service = CFBridgingRetain(SERVICE); val account = CFBridgingRetain(name)
        CFDictionarySetValue(d, kSecAttrService, service); CFDictionarySetValue(d, kSecAttrAccount, account)
        CFRelease(service); CFRelease(account)
        for ((k, v) in more) { CFDictionarySetValue(d, k, v); if (v != null && v != kCFBooleanTrue && v != kSecMatchLimitOne) CFRelease(v) }
        return d
    }

    private fun delete(name: String) { val q = query(name); SecItemDelete(q); CFRelease(q) }

    suspend fun keep(name: String, text: String?, title: String, back: String): Boolean {
        if (text == null) { withContext(Dispatchers.IO) { delete(name) }; return true }
        if (kind() == null) return false
        // Asked once as it is turned on, to be sure: the Keychain doesn't ask as it keeps.
        if (!evaluate(LAContext(), title, back)) return false
        return withContext(Dispatchers.IO) {
            delete(name)
            val access = SecAccessControlCreateWithFlags(null, kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly, kSecAccessControlBiometryAny, null) ?: return@withContext false
            @Suppress("CAST_NEVER_SUCCEEDS")
            val data = (text as NSString).dataUsingEncoding(NSUTF8StringEncoding)
            val add = query(name, kSecValueData to CFBridgingRetain(data), kSecAttrAccessControl to access)
            val status = SecItemAdd(add, null); CFRelease(add)
            status == errSecSuccess
        }
    }

    /** Asked whether anything is kept or not, so a miss looks as any other; then read with the face just given, not asked again. */
    suspend fun take(name: String, title: String, back: String): String? {
        if (kind() == null) return null
        val c = LAContext()
        if (!evaluate(c, title, back)) return null
        return withContext(Dispatchers.IO) {
            val q = query(name, kSecReturnData to kCFBooleanTrue, kSecMatchLimit to kSecMatchLimitOne, kSecUseAuthenticationContext to CFBridgingRetain(c))
            val data = memScoped {
                val out = alloc<CFTypeRefVar>()
                val status = SecItemCopyMatching(q, out.ptr)
                if (status == errSecSuccess) CFBridgingRelease(out.value) as? NSData else null
            }
            CFRelease(q)
            data?.let { NSString.create(data = it, encoding = NSUTF8StringEncoding)?.toString() }
        }
    }
}
