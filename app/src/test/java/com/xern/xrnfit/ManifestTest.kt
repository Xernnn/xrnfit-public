package com.xern.xrnfit

import android.companion.CompanionDeviceService
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/** What the app promises about privacy, held to the manifest. */
class ManifestTest {
    private val android = "http://schemas.android.com/apk/res/android"

    private fun xml(path: String): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(File(path))

    private val manifest = xml("src/main/AndroidManifest.xml")

    private fun permissions(): List<String> {
        val nodes = manifest.getElementsByTagName("uses-permission")
        return (0 until nodes.length).map { (nodes.item(it) as Element).getAttributeNS(android, "name") }
    }

    @Test fun cloud_backup_takes_nothing() {
        val app = manifest.getElementsByTagName("application").item(0) as Element
        assertEquals("false", app.getAttributeNS(android, "allowBackup"))
        assertEquals("@xml/data_extraction_rules", app.getAttributeNS(android, "dataExtractionRules"))
        val cloud = xml("src/main/res/xml/data_extraction_rules.xml").getElementsByTagName("cloud-backup").item(0) as Element
        val excluded = cloud.getElementsByTagName("exclude").let { n -> (0 until n.length).map { (n.item(it) as Element).getAttribute("domain") } }
        assertEquals(setOf("root", "file", "database", "sharedpref", "external", "device_root"), excluded.toSet())
        assertEquals(0, cloud.getElementsByTagName("include").length)
    }

    @Test fun it_never_asks_where_the_phone_is() {
        val asked = permissions()
        assertFalse(asked.any { "LOCATION" in it })
        assertFalse("android.permission.BLUETOOTH_SCAN" in asked)
        assertFalse("android.permission.ACTIVITY_RECOGNITION" in asked)
    }

    @Test fun every_health_connect_permission_xrnfit_asks_for_is_declared() {
        val declared = permissions().toSet()
        val missing = com.xern.xrnfit.health.HealthData.ALL.filter { it !in declared }
        assertEquals(emptyList<String>(), missing)
    }

    @Test fun health_connect_access_is_reading_plus_saving_weighings_and_the_watchs_data() {
        val health = permissions().filter { it.startsWith("android.permission.health.") }.map { it.removePrefix("android.permission.health.") }
        assertEquals(
            setOf(
                "READ_STEPS", "READ_HEART_RATE", "READ_RESTING_HEART_RATE", "READ_SLEEP", "READ_WEIGHT", "READ_HEALTH_DATA_IN_BACKGROUND",
                "WRITE_WEIGHT", "WRITE_STEPS", "WRITE_HEART_RATE", "WRITE_RESTING_HEART_RATE", "WRITE_SLEEP",
                "READ_OXYGEN_SATURATION", "WRITE_OXYGEN_SATURATION", "READ_DISTANCE", "WRITE_DISTANCE",
                "READ_ACTIVE_CALORIES_BURNED", "WRITE_ACTIVE_CALORIES_BURNED",
            ),
            health.toSet(),
        )
    }

    @Test fun it_reads_no_messages_and_sees_no_other_apps_list() {
        val asked = permissions()
        // Notifications reach the watch through the listener the owner turns on, not SMS access.
        assertFalse(asked.any { "SMS" in it })
        assertFalse("android.permission.QUERY_ALL_PACKAGES" in asked)
    }

    @Test fun companion_pairing_is_declared_or_android_refuses_it() {
        // CompanionDeviceManager.associate threw IllegalStateException without this, closing the
        // app the moment "Pair the scale" was pressed (found on the phone, 2026-11-15).
        val nodes = manifest.getElementsByTagName("uses-feature")
        val features = (0 until nodes.length).map { (nodes.item(it) as Element).getAttributeNS(android, "name") }
        assertTrue("android.software.companion_device_setup" in features)
    }

    // The scale's and the watch's comings near reach one service, Android's binding to it guarded
    // by its permission; a name that no longer matched a class would wake neither, silently.
    @Test fun the_presence_service_is_declared_guarded_and_real() {
        val nodes = manifest.getElementsByTagName("service")
        val presence = (0 until nodes.length).map { nodes.item(it) as Element }.filter { s ->
            val actions = s.getElementsByTagName("action")
            (0 until actions.length).any { (actions.item(it) as Element).getAttributeNS(android, "name") == "android.companion.CompanionDeviceService" }
        }
        assertEquals(1, presence.size)
        assertEquals("android.permission.BIND_COMPANION_DEVICE_SERVICE", presence.single().getAttributeNS(android, "permission"))
        val name = presence.single().getAttributeNS(android, "name")
        val type = Class.forName("com.xern.xrnfit" + name, false, javaClass.classLoader)
        assertTrue(CompanionDeviceService::class.java.isAssignableFrom(type))
        val asked = permissions()
        assertTrue("android.permission.REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE" in asked)
        assertTrue("android.permission.REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND" in asked)
    }

    @Test fun no_other_app_can_answer_for_a_held_weighing() {
        val nodes = manifest.getElementsByTagName("receiver")
        val answer = (0 until nodes.length).map { nodes.item(it) as Element }.single { it.getAttributeNS(android, "name") == ".scale.ScaleAnswer" }
        assertEquals("false", answer.getAttributeNS(android, "exported"))
        assertEquals(0, answer.getElementsByTagName("intent-filter").length)
    }

    @Test fun an_update_goes_through_androids_installer_and_its_answer_through_no_other_app() {
        val asked = permissions()
        assertTrue("android.permission.REQUEST_INSTALL_PACKAGES" in asked)
        // Installing without the owner's say, or installing other apps, isn't something xrnfit asks for.
        assertFalse("android.permission.INSTALL_PACKAGES" in asked)
        assertFalse("android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION" in asked)
        val nodes = manifest.getElementsByTagName("receiver")
        val result = (0 until nodes.length).map { nodes.item(it) as Element }.single { it.getAttributeNS(android, "name") == ".data.UpdateResultReceiver" }
        assertEquals("false", result.getAttributeNS(android, "exported"))
        assertEquals(0, result.getElementsByTagName("intent-filter").length)
    }

    @Test fun nothing_is_sent_in_the_clear() {
        val config = xml("src/main/res/xml/network_security.xml").getElementsByTagName("base-config").item(0) as Element
        assertEquals("false", config.getAttribute("cleartextTrafficPermitted"))
        assertTrue(File("src/main/res/xml/network_security.xml").readText().contains("domain-config").not())
    }
}
