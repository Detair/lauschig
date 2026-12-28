package io.wolftown.lauschig

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import org.xmlpull.v1.XmlPullParser
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The app's data stays on its device: no cloud backup, and nothing goes along to a new one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BackupRulesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun theManifest_allowsNoBackup_andNamesTheRules() {
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        // Robolectric does not read this attribute: from the source, tests run in the module's directory.
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val app = manifest.getElementsByTagName("application").item(0) as Element
        assertEquals("@xml/data_extraction_rules", app.getAttribute("android:dataExtractionRules"))
        assertEquals("false", app.getAttribute("android:fullBackupContent"))
    }

    @Test fun bothWays_leaveOutEveryDomain_andIncludeNothing() {
        val excluded = mutableMapOf<String, MutableSet<String>>()
        var section = ""
        context.resources.getXml(R.xml.data_extraction_rules).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG) continue
                when (xml.name) {
                    "data-extraction-rules" -> Unit
                    "exclude" -> {
                        assertEquals(".", xml.getAttributeValue(null, "path"))
                        excluded.getValue(section) += xml.getAttributeValue(null, "domain")
                    }
                    "cloud-backup", "device-transfer" -> { section = xml.name; excluded[section] = mutableSetOf() }
                    else -> throw AssertionError("unexpected: ${xml.name}")
                }
            }
        }
        val all = listOf("root", "file", "database", "sharedpref", "external").flatMap { if (it == "external") listOf(it) else listOf(it, "device_$it") }.toSet()
        assertEquals(mapOf("cloud-backup" to all, "device-transfer" to all), excluded)
    }
}
