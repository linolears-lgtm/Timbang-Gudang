package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.AdminRecipientOption
import com.example.domain.AdminTargetSelection
import com.example.ui.theme.LocalIndustrialPalette
import com.example.ui.theme.NumericTypography

/**
 * Shared responsive multi-select recipient picker for Admin commands
 * (used by both LAN Interrupt Alert screen and Forward Invoice Order dialog).
 *
 * - Supports selecting "Semua Karyawan" OR any custom subset of 1, 2, ... employees (not all).
 * - Uses FlowRow so chips wrap cleanly on both compact phones and medium/expanded tablets.
 * - Enforces >= 48dp minimum touch targets and displays clear selection counts & LAN online status.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminRecipientMultiSelector(
    title: String,
    options: List<AdminRecipientOption>,
    selection: AdminTargetSelection,
    onSelectionChange: (AdminTargetSelection) -> Unit,
    allChipSelectedContainer: Color,
    allChipSelectedLabel: Color,
    showLanIpInChip: Boolean = false,
    testTagPrefix: String = "target",
    modifier: Modifier = Modifier
) {
    val palette = LocalIndustrialPalette.current
    val effectiveCount = selection.effectiveTargetCount(options)
    val totalCount = options.size

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                color = when {
                    totalCount == 0 -> palette.surfaceMid
                    effectiveCount == 0 -> palette.coralContainer
                    selection.selectAll -> allChipSelectedContainer
                    else -> palette.tealContainer
                },
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = when {
                        totalCount == 0 -> "0 perangkat"
                        effectiveCount == 0 -> "Pilih minimal 1"
                        selection.selectAll -> "Semua ($totalCount) dipilih"
                        else -> "$effectiveCount dari $totalCount dipilih"
                    },
                    style = NumericTypography.badgeValue,
                    color = when {
                        totalCount == 0 -> palette.textMuted
                        effectiveCount == 0 -> palette.coralBright
                        selection.selectAll -> allChipSelectedLabel
                        else -> palette.tealBright
                    },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilterChip(
                selected = selection.selectAll,
                onClick = { onSelectionChange(selection.selectAllMode()) },
                leadingIcon = {
                    Icon(
                        imageVector = if (selection.selectAll) Icons.Default.Check else Icons.Default.Groups,
                        contentDescription = "Semua Karyawan",
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = {
                    Text(
                        text = "Semua Karyawan ($totalCount)",
                        fontWeight = if (selection.selectAll) FontWeight.Bold else FontWeight.Medium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = allChipSelectedContainer,
                    selectedLabelColor = allChipSelectedLabel,
                    selectedLeadingIconColor = allChipSelectedLabel
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("${testTagPrefix}_all")
            )

            options.forEach { option ->
                val isSelected = selection.isEmployeeSelected(option.employeeUid)
                val chipLabel = when {
                    showLanIpInChip && option.isLanOnline -> "${option.deviceLabel} • ${option.lanIpAddress}"
                    showLanIpInChip -> "${option.deviceLabel} (Cloud)"
                    else -> option.deviceLabel
                }
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectionChange(selection.toggleEmployee(option.employeeUid)) },
                    leadingIcon = when {
                        isSelected -> {
                            {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Terpilih",
                                    modifier = Modifier.size(16.dp),
                                    tint = palette.tealBright
                                )
                            }
                        }
                        option.isLanOnline -> {
                            {
                                Icon(
                                    imageVector = Icons.Default.Wifi,
                                    contentDescription = "Online LAN",
                                    modifier = Modifier.size(16.dp),
                                    tint = palette.emeraldBright
                                )
                            }
                        }
                        else -> null
                    },
                    label = {
                        Text(
                            text = chipLabel,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.tealContainer,
                        selectedLabelColor = palette.tealBright,
                        selectedLeadingIconColor = palette.tealBright
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("${testTagPrefix}_${option.employeeUid}")
                )
            }
        }

        if (totalCount > 1) {
            Text(
                text = if (effectiveCount == 0) {
                    "Ketuk 1 atau beberapa nama karyawan di atas, atau pilih Semua Karyawan."
                } else {
                    "Ketuk beberapa nama untuk memilih lebih dari 1 karyawan tanpa mengirim ke semua."
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (effectiveCount == 0) palette.coralBright else palette.textMuted
            )
        }
    }
}
