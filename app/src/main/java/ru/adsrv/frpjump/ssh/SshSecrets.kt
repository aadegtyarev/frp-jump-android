package ru.adsrv.frpjump.ssh

import android.util.Log
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import ru.adsrv.frpjump.api.WireJson
import ru.adsrv.frpjump.store.SecretBox
import ru.adsrv.frpjump.store.TextStorage

/** A key the app can log in with: OpenSSH private key text, its passphrase if any. */
class SshIdentity(val privateKey: String, val passphrase: String?, val publicLine: String, val slot: SshKeySlot = SshKeySlot.PHONE) {
    override fun toString() = "SshIdentity($publicLine)"
}

/** Which of the app's two keys: the one made on the phone, or the one the owner imported. */
@Serializable
enum class SshKeySlot { PHONE, IMPORTED }

/**
 * A key the owner may pick for "Use key login", bound to its public line:
 * the line, not the slot, says which key it is, so a key replaced in
 * Settings meanwhile is no longer this one.
 */
@Serializable
data class SshKeyChoice(val slot: SshKeySlot, val publicLine: String, val revision: String? = null)

@Serializable
private data class StoredKey(
    @SerialName("private_sealed") val privateSealed: String,
    @SerialName("passphrase_sealed") val passphraseSealed: String? = null,
    @SerialName("public_line") val publicLine: String,
    val revision: String? = null,
)

@Serializable
private data class StoredKeys(val generated: StoredKey? = null, val imported: StoredKey? = null)

/**
 * The app's own ed25519 key (made on first use) and an optional imported
 * one. Private halves and passphrases are sealed with [box]; public lines
 * are stored as they are.
 */
class SshKeyStore(private val storage: TextStorage, private val box: SecretBox) {
    private var keys: StoredKeys = read()

    /** The app's key's `authorized_keys` line; generates the key on first use. */
    @Synchronized
    fun publicLine(comment: String): String {
        keys.generated?.let { return it.publicLine }
        val pair = generateEd25519(comment)
        save(keys.copy(generated = StoredKey(privateSealed = box.seal(pair.privateKey), publicLine = pair.publicLine, revision = java.util.UUID.randomUUID().toString())))
        return pair.publicLine
    }

    @Synchronized
    fun importedPublicLine(): String? = keys.imported?.publicLine

    /** The keys the owner may pick, the phone's first (the default), then the imported one when there is one. */
    @Synchronized
    fun choices(comment: String): List<SshKeyChoice> =
        listOfNotNull(SshKeyChoice(SshKeySlot.PHONE, publicLine(comment), keys.generated?.revision), keys.imported?.let { SshKeyChoice(SshKeySlot.IMPORTED, it.publicLine, it.revision) })

    /** Keys to offer, the imported one first; a key that cannot be unsealed is skipped. */
    @Synchronized
    fun identities(comment: String): List<SshIdentity> {
        publicLine(comment)
        return listOfNotNull(keys.imported?.let { it to SshKeySlot.IMPORTED }, keys.generated?.let { it to SshKeySlot.PHONE })
            .mapNotNull { (stored, slot) -> unseal(stored, slot) }
    }

    /** The key whose public line is [publicLine], unsealed alone; null when there is none or it cannot be unsealed. */
    @Synchronized
    fun identity(publicLine: String): SshIdentity? =
        listOfNotNull(keys.imported?.let { it to SshKeySlot.IMPORTED }, keys.generated?.let { it to SshKeySlot.PHONE })
            .firstOrNull { (stored, _) -> stored.publicLine == publicLine }?.let { (stored, slot) -> unseal(stored, slot) }

    @Synchronized
    fun matches(choice: SshKeyChoice): Boolean {
        val stored = when (choice.slot) { SshKeySlot.PHONE -> keys.generated; SshKeySlot.IMPORTED -> keys.imported }
        return stored?.publicLine == choice.publicLine && stored?.revision == choice.revision
    }

    /** Resolves the selected slot and public identity without falling back to another slot. */
    @Synchronized
    fun identity(choice: SshKeyChoice): SshIdentity? {
        val stored = when (choice.slot) { SshKeySlot.PHONE -> keys.generated; SshKeySlot.IMPORTED -> keys.imported }
        return stored?.takeIf { it.publicLine == choice.publicLine && it.revision == choice.revision }?.let { unseal(it, choice.slot) }
    }

    private fun unseal(stored: StoredKey, slot: SshKeySlot): SshIdentity? = try {
        SshIdentity(box.open(stored.privateSealed), stored.passphraseSealed?.let(box::open), stored.publicLine, slot)
    } catch (e: Exception) {
        Log.w(TAG, "cannot unseal an SSH key: ${e.javaClass.simpleName}")
        null
    }

    /**
     * The phone key's unencrypted OpenSSH text, for export (К4) only; null when there is none or it cannot be unsealed.
     * The one reader of the private half for that purpose: see [SshKeyExport].
     */
    @Synchronized
    fun phoneKeyForExport(): String? = keys.generated?.let { unseal(it, SshKeySlot.PHONE)?.privateKey }

    /**
     * Restore (К4): [pair] becomes the phone key, sealed as a generated key is (the same box, no passphrase). The imported key is
     * not touched. The write is atomic: a failed one leaves the old key.
     */
    @Synchronized
    fun replacePhoneKey(pair: SshKeyPair) {
        save(keys.copy(generated = StoredKey(privateSealed = box.seal(pair.privateKey), publicLine = pair.publicLine, revision = java.util.UUID.randomUUID().toString())))
    }

    /** Stores an imported private key; [publicLine] comes from loading it (see [SshClients.publicLineOf]). */
    @Synchronized
    fun import(privateKey: String, passphrase: String?, publicLine: String) {
        val stored = StoredKey(box.seal(privateKey), passphrase?.takeIf { it.isNotEmpty() }?.let(box::seal), publicLine, java.util.UUID.randomUUID().toString())
        save(keys.copy(imported = stored))
    }

    @Synchronized
    fun removeImported() = save(keys.copy(imported = null))

    @Synchronized
    fun wipe() {
        storage.delete()
        keys = StoredKeys()
    }

    private fun read(): StoredKeys =
        runCatching { storage.read()?.let { WireJson.decodeFromString<StoredKeys>(it) } }.getOrNull() ?: StoredKeys()

    private fun save(value: StoredKeys) {
        storage.write(WireJson.encodeToString(value))
        keys = value
    }

    private companion object {
        const val TAG = "SshKeyStore"
    }
}

/**
 * Passwords the owner ticked "remember" for, sealed with the shared SSH key
 * [box], per (profile, device, port, user): two profiles may both have a
 * device called "wb", and they need not share its password.
 */
class SshPasswords(private val storage: TextStorage, private val box: SecretBox) {
    /**
     * Read on first use, not when the app starts: the v1 upgrade rewrites
     * the file's keys off the main thread meanwhile ([migrateLegacy]), and a
     * copy read before it would save the old keys back.
     */
    private var loaded: Map<String, String>? = null

    private val sealed: Map<String, String>
        get() = loaded ?: read().also { loaded = it }

    @Synchronized
    fun get(profile: String, device: String, port: Int, user: String): String? {
        val value = sealed[key(profile, device, port, user)] ?: return null
        return try {
            box.open(value)
        } catch (e: Exception) {
            Log.w(TAG, "cannot unseal a password: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Whether a password is kept for this login; cheap, nothing is unsealed. */
    @Synchronized
    fun has(profile: String, device: String, port: Int, user: String): Boolean = key(profile, device, port, user) in sealed

    @Synchronized
    fun remember(profile: String, device: String, port: Int, user: String, password: String) =
        save(sealed + (key(profile, device, port, user) to box.seal(password)))

    @Synchronized
    fun forget(profile: String, device: String, port: Int, user: String) {
        val k = key(profile, device, port, user)
        if (k in sealed) save(sealed - k)
    }

    /** Drops every password of [profile] ("Forget profile"). */
    @Synchronized
    fun forgetProfile(profile: String) {
        val kept = sealed.filterKeys { profileOf(it) != profile }
        if (kept != sealed) save(kept)
    }

    @Synchronized
    fun wipe() {
        storage.delete()
        loaded = emptyMap()
    }

    private fun read(): Map<String, String> =
        runCatching { storage.read()?.let { WireJson.decodeFromString<Map<String, String>>(it) } }.getOrNull().orEmpty()

    private fun save(value: Map<String, String>) {
        storage.write(WireJson.encodeToString(value))
        loaded = value
    }

    companion object {
        private const val TAG = "SshPasswords"

        private fun key(profile: String, device: String, port: Int, user: String) =
            WireJson.encodeToString(listOf(profile, device, port.toString(), user))

        private fun profileOf(key: String): String? =
            runCatching { WireJson.decodeFromString<List<String>>(key) }.getOrNull()?.takeIf { it.size == 4 }?.first()

        /**
         * v1 keyed passwords by `[device, port, user]`; on upgrade they become
         * [profile]'s. The sealed values stay as they are (same key). Null
         * when [text] needs no change, so running it again changes nothing.
         */
        fun migrateLegacy(text: String, profile: String): String? {
            val stored = runCatching { WireJson.decodeFromString<Map<String, String>>(text) }.getOrNull() ?: return null
            val migrated = stored.mapKeys { (key, _) ->
                val parts = runCatching { WireJson.decodeFromString<List<String>>(key) }.getOrNull()
                if (parts?.size == 3) WireJson.encodeToString(listOf(profile) + parts) else key
            }
            return if (migrated == stored) null else WireJson.encodeToString(migrated)
        }
    }
}
