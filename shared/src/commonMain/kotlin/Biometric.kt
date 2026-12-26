package com.streamlah

import kotlinx.serialization.Serializable

/**
 * What a phone opens with besides a PIN: its owner's finger or face. Each kind says itself as the phone does: an iPhone's
 * Face ID or Touch ID, an Android's fingerprint, face, or either where it has both and can't say which was set up.
 */
enum class BioKind {
    FaceId, TouchId, Fingerprint, Face, Either;
    val face get() = this == FaceId || this == Face
    /** The switch that turns it on. */
    val unlock get() = when (this) { FaceId -> tr("Unlock with Face ID"); TouchId -> tr("Unlock with Touch ID"); Fingerprint -> tr("Unlock with fingerprint"); Face -> tr("Unlock with face"); Either -> tr("Unlock with fingerprint or face") }
    /** The button, or the pad's key, that asks for it. */
    val use get() = when (this) { FaceId -> tr("Use Face ID"); TouchId -> tr("Use Touch ID"); Fingerprint -> tr("Use fingerprint"); Face -> tr("Use face"); Either -> tr("Use fingerprint or face") }
    val icon get() = if (face) Icons.faceScan else Icons.fingerprint
    /** [unlock] in English: its name in [settingsIndex], found only where it is this phone's. */
    val unlockWord get() = when (this) { FaceId -> "Unlock with Face ID"; TouchId -> "Unlock with Touch ID"; Fingerprint -> "Unlock with fingerprint"; Face -> "Unlock with face"; Either -> "Unlock with fingerprint or face" }
}
val bioUnlockWords = BioKind.entries.map { it.unlockWord }.toSet()

/**
 * A phone's finger or face: [any] opens a profile (only a check, as its PIN is); [strong], where the phone has one strong
 * enough to keep a key behind (Android's class 3, every iPhone's), opens a private space. Null where only a weak one is
 * set up (most Androids' face unlock): there the space has none, alike for everyone.
 */
data class Biometric(val any: BioKind, val strong: BioKind?)

/**
 * This phone's alone, never synced nor in a backup, as a space's PIN is (the owner chose so): which profiles open with the
 * finger or face here, which spaces do (their key is behind it, in [spaceFaceSecret]), and what has been offered once.
 */
@Serializable
data class BioHere(val profiles: Set<String> = emptySet(), /** By [spaceOwner]: the one space of each profile that opens so. */ val spaces: Map<String, String> = emptyMap(), val offered: Set<String> = emptySet())

const val BIO_SECRET = "biometric"
/** The secret a profile's space key is kept in behind the finger or face, named without saying which profile. One space a profile on a phone. */
fun spaceFaceSecret(profile: String) = "space-face-" + spaceOwner(profile)

/** Offered once, after a PIN opened [profile] (a profile) or [space] (the space of the profile in use). */
data class BioOffer(val profile: String? = null, val space: String? = null) { val key get() = profile ?: "space:$space" }

/** What an iPhone shows as Face ID is first asked for (iosApp/Info.plist's NSFaceIDUsageDescription, put into each language by tools/iphone.sh). */
@Suppress("unused") val faceIdQuestion get() = tr("Face ID opens your locked profiles and private space, as you choose, on this iPhone only.")
/** What an iPhone says as it asks to reach this network (Info.plist, tools/iphone.sh). */
@Suppress("unused") val networkQuestion get() = tr("Streamlah reaches your TV, computer, media server or NAS on this network.")
