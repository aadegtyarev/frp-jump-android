package ru.adsrv.frpjump.files

import kotlinx.coroutines.flow.flowOf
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
}
