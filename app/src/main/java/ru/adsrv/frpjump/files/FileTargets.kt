package ru.adsrv.frpjump.files

import ru.adsrv.frpjump.ssh.SshAuth
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Whose files a file screen shows: a device and SSH port of a profile, and the login to use. */
data class FilesTarget(
    val profile: String,
    val device: String,
    val port: Int,
    val user: String,
    val auth: SshAuth,
)

/**
 * File screens opened in this run, by the id their route carries: a typed
 * password must not go into a route, so it waits here, in memory only.
 */
class FileTargets {
    private val next = AtomicInteger(1)
    private val targets = ConcurrentHashMap<Int, FilesTarget>()
    private val wbTargets = ConcurrentHashMap<Int, WbFilesTarget>()

    fun put(target: FilesTarget): Int = next.getAndIncrement().also { targets[it] = target }

    fun get(id: Int): FilesTarget? = targets[id]

    fun putWb(target: WbFilesTarget): Int = next.getAndIncrement().also { wbTargets[it] = target }

    fun getWb(id: Int): WbFilesTarget? = wbTargets[id]

    /** Another login for the same screen ("Change login"). */
    fun replace(id: Int, target: FilesTarget) {
        targets[id] = target
    }

    /** The file screens open now (each until its screen is closed). */
    fun all(): List<FilesTarget> = targets.values.toList()

    fun remove(id: Int) {
        targets.remove(id)
        wbTargets.remove(id)?.closePending()
    }
}
