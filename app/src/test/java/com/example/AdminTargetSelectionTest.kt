package com.example

import com.example.domain.AdminTargetSelection
import com.example.domain.LanPeer
import com.example.domain.PairedDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminTargetSelectionTest {

    private val pairedDevices = listOf(
        PairedDevice(
            employeeUid = "emp-1",
            employeeEmail = "budi@gudang.id",
            deviceLabel = "HP Budi",
            status = "active",
            pinVersion = 1
        ),
        PairedDevice(
            employeeUid = "emp-2",
            employeeEmail = "sari@gudang.id",
            deviceLabel = "HP Sari",
            status = "active",
            pinVersion = 1
        ),
        PairedDevice(
            employeeUid = "emp-3",
            employeeEmail = "andi@gudang.id",
            deviceLabel = "HP Andi",
            status = "active",
            pinVersion = 1
        ),
        PairedDevice(
            employeeUid = "emp-revoked",
            employeeEmail = "lama@gudang.id",
            deviceLabel = "HP Lama",
            status = "revoked",
            pinVersion = 1
        )
    )

    private val lanPeers = listOf(
        // Same UID as emp-1 (should deduplicate and enrich with LAN IP)
        LanPeer(
            serviceName = "timbang-emp-1",
            employeeUid = "emp-1",
            deviceLabel = "HP Budi LAN",
            ipAddress = "192.168.1.21",
            port = 8989
        ),
        // LAN-only employee peer not yet in pairedDevices
        LanPeer(
            serviceName = "timbang-emp-4",
            employeeUid = "emp-4",
            deviceLabel = "HP Dedi",
            ipAddress = "192.168.1.24",
            port = 8989
        )
    )

    @Test
    fun toggleFlow_allowsSelectingMultipleEmployeesWithoutSelectingAll() {
        val options = AdminTargetSelection.buildRecipientOptions(pairedDevices, lanPeers)
        assertEquals(4, options.size)

        // Default is Select All
        var selection = AdminTargetSelection()
        assertTrue(selection.selectAll)
        assertEquals(4, selection.effectiveTargetCount(options))
        assertTrue(selection.hasValidTargets(options))

        // Tapping 1st employee switches from All to single selection
        selection = selection.toggleEmployee("emp-1")
        assertFalse(selection.selectAll)
        assertEquals(setOf("emp-1"), selection.selectedUids)
        assertTrue(selection.isEmployeeSelected("emp-1"))
        assertFalse(selection.isEmployeeSelected("emp-2"))
        assertEquals(1, selection.effectiveTargetCount(options))

        // Tapping 2nd employee accumulates multi-select (2 of 4, NOT all)
        selection = selection.toggleEmployee("emp-3")
        assertFalse(selection.selectAll)
        assertEquals(setOf("emp-1", "emp-3"), selection.selectedUids)
        assertEquals(2, selection.effectiveTargetCount(options))
        assertTrue(selection.hasValidTargets(options))

        // Deselecting 2nd employee leaves 1 selected
        selection = selection.toggleEmployee("emp-3")
        assertEquals(setOf("emp-1"), selection.selectedUids)
        assertEquals(1, selection.effectiveTargetCount(options))

        // Deselecting last employee leaves 0 selected -> invalid for dispatch
        selection = selection.toggleEmployee("emp-1")
        assertFalse(selection.selectAll)
        assertTrue(selection.selectedUids.isEmpty())
        assertEquals(0, selection.effectiveTargetCount(options))
        assertFalse(selection.hasValidTargets(options))

        // Tapping Select All restores All mode
        selection = selection.selectAllMode()
        assertTrue(selection.selectAll)
        assertTrue(selection.selectedUids.isEmpty())
        assertEquals(4, selection.effectiveTargetCount(options))
        assertTrue(selection.hasValidTargets(options))
    }

    @Test
    fun buildRecipientOptions_deduplicatesAndFiltersRevokedDevices() {
        val options = AdminTargetSelection.buildRecipientOptions(pairedDevices, lanPeers)
        val uids = options.map { it.employeeUid }

        assertEquals(listOf("emp-1", "emp-2", "emp-3", "emp-4"), uids)
        assertFalse("emp-revoked" in uids)

        val budi = options.first { it.employeeUid == "emp-1" }
        assertTrue(budi.isLanOnline)
        assertEquals("192.168.1.21", budi.lanIpAddress)
        assertEquals("HP Budi", budi.deviceLabel)

        val sari = options.first { it.employeeUid == "emp-2" }
        assertFalse(sari.isLanOnline)
    }

    @Test
    fun resolveDispatchTargets_returnsExactSubsetWhenMultiSelectedAndAllWhenSelectAll() {
        val subsetSelection = AdminTargetSelection(
            selectAll = false,
            selectedUids = setOf("emp-2", "emp-4")
        )
        val subsetTargets = AdminTargetSelection.resolveDispatchTargets(
            selection = subsetSelection,
            pairedDevices = pairedDevices,
            lanPeers = lanPeers
        )
        assertEquals(
            setOf("emp-2" to "HP Sari", "emp-4" to "HP Dedi"),
            subsetTargets.toSet()
        )

        val allSelection = AdminTargetSelection(selectAll = true)
        val allTargets = AdminTargetSelection.resolveDispatchTargets(
            selection = allSelection,
            pairedDevices = pairedDevices,
            lanPeers = lanPeers
        )
        assertEquals(4, allTargets.size)
        assertEquals(setOf("emp-1", "emp-2", "emp-3", "emp-4"), allTargets.map { it.first }.toSet())
    }

    @Test
    fun reconcileSavedWithAvailable_prunesRevokedAndFallsBackToAllWhenNoneRemain() {
        val availableUids = setOf("emp-1", "emp-2", "emp-3")

        // One remembered employee revoked, one still active -> keeps remaining active employee
        val partialSaved = AdminTargetSelection(
            selectAll = false,
            selectedUids = setOf("emp-2", "emp-revoked")
        )
        val reconciledPartial = partialSaved.reconcileSavedWithAvailable(availableUids)
        assertFalse(reconciledPartial.selectAll)
        assertEquals(setOf("emp-2"), reconciledPartial.selectedUids)

        // All remembered employees revoked -> gracefully falls back to Select All
        val allStaleSaved = AdminTargetSelection(
            selectAll = false,
            selectedUids = setOf("emp-revoked", "emp-deleted")
        )
        val reconciledFallback = allStaleSaved.reconcileSavedWithAvailable(availableUids)
        assertTrue(reconciledFallback.selectAll)
        assertTrue(reconciledFallback.selectedUids.isEmpty())
    }
}
