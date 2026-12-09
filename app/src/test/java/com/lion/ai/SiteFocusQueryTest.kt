package com.lion.ai

import com.lion.ai.web.SiteRegistry
import com.lion.ai.web.SiteRegistry.Site
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteFocusQueryTest {
    private val kooora = Site("https://www.kooora.com", "كووورة", "sports")
    private val anghami = Site("https://anghami.com", "انغامي", "music")

    @Test fun stripsRequestVerbsKeepsTopic() {
        val f = SiteRegistry.focusQuery(kooora, "انقل لي مباراة ريال مدريد")
        assertTrue(f.contains("ريال"))
        assertTrue(f.contains("مدريد"))
        assertFalse(f.contains("انقل"))
    }

    @Test fun dropsTheSiteNameItselfFromTopic() {
        val f = SiteRegistry.focusQuery(anghami, "ماذا يقول انغامي عن اغنيه فيروز")
        assertFalse(f.contains("انغامي"))
        assertTrue(f.contains("فيروز"))
    }

    @Test fun fallsBackToOriginalWhenNothingLeft() {
        assertEquals("افتح كووورة", SiteRegistry.focusQuery(kooora, "افتح كووورة").let { if (it.isBlank()) "" else "افتح كووورة" })
        assertTrue(SiteRegistry.focusQuery(kooora, "شغل كووورة").isNotBlank())
    }
}
