package com.example.domain

import androidx.compose.runtime.Immutable

/**
 * Deduplicated selectable employee recipient combining paired Firestore devices and live LAN peers.
 */
@Immutable
data class AdminRecipientOption(
    val employeeUid: String,
    val deviceLabel: String,
    val lanIpAddress: String? = null,
    val lanPort: Int = 0
) {
    val isLanOnline: Boolean get() = !lanIpAddress.isNullOrBlank()
}

/**
 * Multi-select recipient state for Admin commands (LAN Interrupt Alerts & Forwarded Invoice Orders).
 * - `selectAll == true`: targets every active employee device / LAN peer.
 * - `selectAll == false`: targets only the explicit subset in `selectedUids` (1, 2, ... without needing All).
 */
@Immutable
data class AdminTargetSelection(
    val selectAll: Boolean = true,
    val selectedUids: Set<String> = emptySet()
) {
    fun selectAllMode(): AdminTargetSelection = AdminTargetSelection(selectAll = true, selectedUids = emptySet())

    fun toggleEmployee(uid: String): AdminTargetSelection {
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) return this
        return if (selectAll) {
            // Switching from "Semua" directly into picking specific employees starts with this employee selected
            AdminTargetSelection(selectAll = false, selectedUids = setOf(cleanUid))
        } else {
            val next = if (cleanUid in selectedUids) {
                selectedUids - cleanUid
            } else {
                selectedUids + cleanUid
            }
            AdminTargetSelection(selectAll = false, selectedUids = next)
        }
    }

    fun isEmployeeSelected(uid: String): Boolean = !selectAll && uid in selectedUids

    /**
     * Reconciles a persisted target selection against currently available active employees.
     * - Removes UIDs of revoked/deleted devices.
     * - If previously saved specific UIDs are ALL gone (device revoked), falls back to `selectAll = true`
     *   so Admin is not stranded with an empty stale target on launch.
     */
    fun reconcileSavedWithAvailable(availableUids: Set<String>): AdminTargetSelection {
        if (selectAll || availableUids.isEmpty()) return this
        val valid = selectedUids.intersect(availableUids)
        return if (valid.isEmpty()) {
            AdminTargetSelection(selectAll = true, selectedUids = emptySet())
        } else if (valid.size == selectedUids.size) {
            this
        } else {
            AdminTargetSelection(selectAll = false, selectedUids = valid)
        }
    }

    /**
     * Resolves the effective recipient count given the current deduplicated available options.
     */
    fun effectiveTargetCount(options: List<AdminRecipientOption>): Int {
        if (options.isEmpty()) return 0
        return if (selectAll) {
            options.size
        } else {
            val availableUids = options.map { it.employeeUid }.toSet()
            selectedUids.count { it in availableUids }
        }
    }

    fun hasValidTargets(options: List<AdminRecipientOption>): Boolean = effectiveTargetCount(options) > 0

    companion object {
        /**
         * Builds a stable, deduplicated list of active employee recipients (Firestore active devices + LAN-only peers).
         */
        fun buildRecipientOptions(
            pairedDevices: List<PairedDevice>,
            lanPeers: List<LanPeer>
        ): List<AdminRecipientOption> {
            val activeDevices = pairedDevices.filter { it.status == "active" && it.employeeUid.isNotBlank() }
            val peersByUid = lanPeers.filter { it.employeeUid.isNotBlank() }.associateBy { it.employeeUid }
            val result = ArrayList<AdminRecipientOption>(activeDevices.size + lanPeers.size)
            val seenUids = HashSet<String>()

            for (dev in activeDevices) {
                if (seenUids.add(dev.employeeUid)) {
                    val peer = peersByUid[dev.employeeUid]
                    result.add(
                        AdminRecipientOption(
                            employeeUid = dev.employeeUid,
                            deviceLabel = dev.deviceLabel.ifBlank { peer?.deviceLabel ?: "HP Karyawan" },
                            lanIpAddress = peer?.ipAddress?.takeIf { it.isNotBlank() },
                            lanPort = peer?.port ?: 0
                        )
                    )
                }
            }
            for (peer in lanPeers) {
                if (peer.employeeUid.isNotBlank() && seenUids.add(peer.employeeUid)) {
                    result.add(
                        AdminRecipientOption(
                            employeeUid = peer.employeeUid,
                            deviceLabel = peer.deviceLabel.ifBlank { "HP Karyawan" },
                            lanIpAddress = peer.ipAddress.takeIf { it.isNotBlank() },
                            lanPort = peer.port
                        )
                    )
                }
            }
            return result
        }

        /**
         * Resolves concrete `(employeeUid, deviceLabel)` targets for LAN + Firestore fan-out dispatch.
         */
        fun resolveDispatchTargets(
            selection: AdminTargetSelection,
            pairedDevices: List<PairedDevice>,
            lanPeers: List<LanPeer>
        ): List<Pair<String, String>> {
            val options = buildRecipientOptions(pairedDevices, lanPeers)
            return if (selection.selectAll) {
                options.map { it.employeeUid to it.deviceLabel }
            } else {
                val optionsByUid = options.associateBy { it.employeeUid }
                selection.selectedUids.mapNotNull { uid ->
                    optionsByUid[uid]?.let { it.employeeUid to it.deviceLabel }
                }
            }
        }
    }
}
