package com.example

import com.example.data.notification.NotificationHelper
import com.example.data.notification.OemBatteryHelper
import com.example.data.notification.OemVendor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAndOemHelperTest {

    @Test
    fun detectVendorMapsMajorOemBrandsAccurately() {
        assertEquals(OemVendor.XIAOMI, OemBatteryHelper.detectVendor("Xiaomi"))
        assertEquals(OemVendor.XIAOMI, OemBatteryHelper.detectVendor("Redmi"))
        assertEquals(OemVendor.XIAOMI, OemBatteryHelper.detectVendor("POCO"))
        assertEquals(OemVendor.VIVO, OemBatteryHelper.detectVendor("vivo"))
        assertEquals(OemVendor.VIVO, OemBatteryHelper.detectVendor("iQOO"))
        assertEquals(OemVendor.OPPO, OemBatteryHelper.detectVendor("OPPO"))
        assertEquals(OemVendor.OPPO, OemBatteryHelper.detectVendor("realme"))
        assertEquals(OemVendor.SAMSUNG, OemBatteryHelper.detectVendor("samsung"))
        assertEquals(OemVendor.GENERIC, OemBatteryHelper.detectVendor("Google"))
        assertEquals(OemVendor.GENERIC, OemBatteryHelper.detectVendor(""))
    }

    @Test
    fun registeredUrgentChannelsIncludesFcmAndLanAlerts() {
        val ids = NotificationHelper.registeredUrgentChannels.map { it.id }.toSet()
        assertTrue(ids.contains(NotificationHelper.CHANNEL_FCM_CALLING_CARD))
        assertTrue(ids.contains(NotificationHelper.CHANNEL_LAN_ALERT))
    }
}
