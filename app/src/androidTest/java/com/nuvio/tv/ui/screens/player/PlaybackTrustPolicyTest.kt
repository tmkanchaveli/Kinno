package com.nuvio.tv.ui.screens.player

import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.xmlpull.v1.XmlPullParser

class PlaybackTrustPolicyTest {
    @Test fun packagedUserTrustIsLimitedToHomeServerNames() {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val baseAnchors = mutableSetOf<String>()
        val homeAnchors = mutableSetOf<String>()
        val homeNames = mutableMapOf<String, Boolean>()
        var home = false
        resources.getXml(R.xml.network_security_config).use { parser ->
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "domain-config" -> home = true
                        "domain" -> {
                            val children = parser.getAttributeBooleanValue(null, "includeSubdomains", false)
                            homeNames[parser.nextText().trim()] = children
                        }
                        "certificates" -> {
                            val id = parser.getAttributeResourceValue(null, "src", 0)
                            val source = if (id != 0) resources.getResourceEntryName(id) else parser.getAttributeValue(null, "src")
                            (if (home) homeAnchors else baseAnchors).add(source)
                        }
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "domain-config") home = false
                }
            }
        }
        assertEquals(setOf("system", "isrgrootx1", "isrg_root_x2"), baseAnchors)
        assertEquals(baseAnchors + "user", homeAnchors)
        assertEquals(mapOf("home.arpa" to true, "local" to true, "localhost" to false), homeNames)
    }
}
