package ru.adsrv.frpjump.files

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import ru.adsrv.frpjump.ssh.SshAuth

class WbFilesTargetTest {
    @Test fun cloudTargetHasItsOwnRouteAndIsNotAnFrpTarget() {
        val targets = FileTargets()
        val frp = FilesTarget("p", "device", 22, "root", SshAuth.Key)
        val wb = WbFilesTarget("p", "org", "serial", "controller", "root", flowOf(true)) { error("not opened") }
        val frpId = targets.put(frp)
        val wbId = targets.putWb(wb)
        assertFalse(frpId == wbId)
        assertSame(wb, targets.getWb(wbId))
        assertNull(targets.get(wbId))
        assertEquals(listOf(frp), targets.all())
        targets.remove(wbId)
        assertNull(targets.getWb(wbId))
        assertSame(frp, targets.get(frpId))
    }
    @Test fun readyConnectionIsTakenOnceOrClosedWhenAbandoned() = runBlocking {
        var closed = 0
        val first = object : WbFilesConnection {
            override val fs: RemoteFs get() = error("not used")
            override fun close() { closed++ }
        }
        var fresh = 0
        val target = WbFilesTarget("p", "o", "s", "title", "root", flowOf(true), first = first) { fresh++; first }
        assertSame(first, target.open())
        assertSame(first, target.open())
        assertEquals(1, fresh)
        target.closePending()
        assertEquals(0, closed)
        val abandoned = WbFilesTarget("p", "o", "s", "title", "root", flowOf(true), first = first) { error("unused") }
        val targets = FileTargets()
        targets.remove(targets.putWb(abandoned))
        assertEquals(1, closed)
        val revoked = WbFilesTarget("p", "o", "s", "title", "root", flowOf(true), first = first, admit = { false }) { error("unused") }
        try { revoked.open(); throw AssertionError("opened") } catch (_: java.io.IOException) { }
        assertEquals(2, closed)
    }
}
