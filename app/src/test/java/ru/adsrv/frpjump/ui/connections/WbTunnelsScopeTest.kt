package ru.adsrv.frpjump.ui.connections

import org.junit.Assert.*
import org.junit.Test
import ru.adsrv.frpjump.devices.DeviceRow
import ru.adsrv.frpjump.wbcloud.WbCatalogView
import ru.adsrv.frpjump.wbcloud.WbOrganization

class WbTunnelsScopeTest {
    @Test fun exactOrganizationControllerAndSerialAreRequired() {
        val scope = WbDeviceScope("profile", "org", "controller", "WB-1")
        val row = DeviceRow("controller", true, null, false, label = "Boiler", serialNumber = "WB-1")
        val view = WbCatalogView(selected = WbOrganization("org", "Organization"), controllers = listOf(row))
        assertEquals(scope, wbScope(listOf("wb", "profile", "org", "controller", "WB-1")))
        assertEquals(row, wbScopedRow(scope, view))
        assertNull(wbScopedRow(scope, view.copy(selected = WbOrganization("other", "Other"))))
        assertNull(wbScopedRow(scope.copy(serial = "WB-2"), view))
        assertNull(wbScopedRow(scope, view.copy(controllers = listOf(row, row))))
        assertNull(wbScopedRow(scope, view.copy(reauthentication = true)))
        assertNull(wbScope(listOf("wb", "profile", "org", "controller")))
    }
}
