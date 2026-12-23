package com.shlok.ezer.proactive

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class ProactiveManifestTest {
    private val ns = "http://schemas.android.com/apk/res/android"

    @Test fun listenerIsDisabledByDefaultAndOnlyFiltersOngoing() {
        val manifests = com.shlok.ezer.core.RepoSources().allMainManifests()
        org.junit.Assert.assertTrue("No Android manifests discovered", manifests.isNotEmpty())
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val s = manifests.flatMap { manifest ->
            val services = factory.newDocumentBuilder().parse(manifest).getElementsByTagName("service")
            (0 until services.length).map { services.item(it) as Element }
        }.single {
            val n = it.getAttributeNS(ns, "name")
            n == ".proactive.NoticeListenerService" || n == "com.shlok.ezer.proactive.NoticeListenerService"
        }
        assertEquals("false", s.getAttributeNS(ns, "enabled"))
        assertEquals("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", s.getAttributeNS(ns, "permission"))
        val metas = s.getElementsByTagName("meta-data")
        val filters = (0 until metas.length).map { metas.item(it) as Element }
            .single { it.getAttributeNS(ns, "name") == "android.service.notification.disabled_filter_types" }
        assertEquals("ongoing", filters.getAttributeNS(ns, "value"))
    }
}
