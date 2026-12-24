package com.shlok.ezer

import com.shlok.ezer.design.R as DesignR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ManifestProvidersTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun allMainManifests(): List<File> = com.shlok.ezer.core.RepoSources().allMainManifests()

    @Test
    fun fileProvidersGrantUriPermissionsAndStayPrivate() {
        val manifests = allMainManifests()
        assertTrue("no manifests found", manifests.isNotEmpty())
        var fileProviders = 0
        for (manifest in manifests) {
            val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(manifest)
            val providers = doc.getElementsByTagName("provider")
            for (i in 0 until providers.length) {
                val p = providers.item(i) as Element
                val metas = p.getElementsByTagName("meta-data")
                val isFileProvider = (0 until metas.length).any {
                    (metas.item(it) as Element).getAttributeNS(androidNs, "name") == "android.support.FILE_PROVIDER_PATHS"
                }
                if (!isFileProvider) continue
                fileProviders++
                val name = p.getAttributeNS(androidNs, "name")
                assertEquals("${manifest.path}: $name grantUriPermissions", "true", p.getAttributeNS(androidNs, "grantUriPermissions"))
                assertEquals("${manifest.path}: $name exported", "false", p.getAttributeNS(androidNs, "exported"))
            }
        }
        assertTrue("expected at least one FileProvider", fileProviders > 0)
    }

    @Test
    fun helperHandoffProviderIsOnlyReachableWithShellLevelPermission() {
        val p = allMainManifests().flatMap { manifest ->
            val providers = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(manifest).getElementsByTagName("provider")
            (0 until providers.length).map { providers.item(it) as Element }
        }.single { it.getAttributeNS(androidNs, "name").endsWith(".shell.HelperHandoffProvider") }
        assertEquals("com.shlok.ezer.shell.HelperHandoffProvider", p.getAttributeNS(androidNs, "name"))
        assertEquals("true", p.getAttributeNS(androidNs, "exported"))
        assertEquals("android.permission.INTERACT_ACROSS_USERS_FULL", p.getAttributeNS(androidNs, "permission"))
        assertEquals("\${applicationId}.helper", p.getAttributeNS(androidNs, "authorities"))
    }

    
    @Test
    fun computerAccessServiceIsOnlyStartableWithShellLevelPermission() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val services = doc.getElementsByTagName("service")
        val s = (0 until services.length).map { services.item(it) as Element }
            .single { it.getAttributeNS(androidNs, "name") == ".mcp.McpService" }
        assertEquals("true", s.getAttributeNS(androidNs, "exported"))
        assertEquals("android.permission.INTERACT_ACROSS_USERS_FULL", s.getAttributeNS(androidNs, "permission"))
        assertEquals("specialUse", s.getAttributeNS(androidNs, "foregroundServiceType"))
        assertEquals(0, s.getElementsByTagName("intent-filter").length)
    }

    @Test
    fun standbyRecoveryServiceOnlyAcceptsSystemJobBinding() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val services = doc.getElementsByTagName("service")
        val service = (0 until services.length).map { services.item(it) as Element }
            .single { it.getAttributeNS(androidNs, "name") == ".calls.CallStandbyRecoveryJob" }
        assertEquals("false", service.getAttributeNS(androidNs, "exported"))
        assertEquals("android.permission.BIND_JOB_SERVICE", service.getAttributeNS(androidNs, "permission"))
    }

    
    @Test
    fun everyComponentClassExists() {
        val manifests = allMainManifests()
        assertTrue("no manifests found", manifests.isNotEmpty())
        var total = 0
        for (manifest in manifests) {
            val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(manifest)
            val names = listOf("application", "activity", "service", "receiver", "provider").flatMap { tag ->
                val nodes = doc.getElementsByTagName(tag)
                (0 until nodes.length).map { nodes.item(it) as Element }
                    // Only the app module names an Application class. A library's <application> just holds its components.
                    .filterNot { tag == "application" && !it.hasAttributeNS(androidNs, "name") && manifest.canonicalFile != File("src/main/AndroidManifest.xml").canonicalFile }
                    .map { it.getAttributeNS(androidNs, "name") }
            }
            total += names.size
            for (n in names) {
                val full = if (n.startsWith(".")) "com.shlok.ezer$n" else n
                assertTrue("${manifest.path}: $full is not a class", runCatching { Class.forName(full, false, javaClass.classLoader) }.isSuccess)
            }
        }
        assertTrue(total > 5)
    }

    
    @Test
    fun testApkComponentsAreJavaClassesWithMatchingNames() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/androidTest/AndroidManifest.xml"))
        val names = listOf("activity", "service", "receiver", "provider").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { (nodes.item(it) as Element).getAttributeNS(androidNs, "name") }
        }
        assertTrue(names.isNotEmpty())
        for (n in names) {
            val path = "src/androidTest/java/${n.replace('.', '/')}"
            assertTrue("$n has no Java source at $path.java", File("$path.java").isFile)
        }
    }

    
    @Test
    fun cameraIsDeclaredAsOptionalFeature() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val features = doc.getElementsByTagName("uses-feature")
        val camera = (0 until features.length).map { features.item(it) as Element }
            .singleOrNull { it.getAttributeNS(androidNs, "name") == "android.hardware.camera" }
        assertTrue("uses-feature android.hardware.camera is missing", camera != null)
        assertEquals("false", camera!!.getAttributeNS(androidNs, "required"))
    }

    
    @Test
    fun locationIsDeclaredAsAnOptionalFeature() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val nodes = doc.getElementsByTagName("uses-feature")
        val features = (0 until nodes.length).map { nodes.item(it) as Element }
            .associateBy { it.getAttributeNS(androidNs, "name") }
        for (name in listOf("android.hardware.location", "android.hardware.location.gps")) {
            val feature = features[name]
            assertTrue("uses-feature $name is missing", feature != null)
            assertEquals(name, "false", feature!!.getAttributeNS(androidNs, "required"))
        }
    }

    
    @Test
    fun selfCheckTargetIsOnlyStartableWithShellLevelPermission() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val activities = doc.getElementsByTagName("activity")
        val a = (0 until activities.length).map { activities.item(it) as Element }
            .single { it.getAttributeNS(androidNs, "name") == ".selfcheck.SelfCheckTargetActivity" }
        assertEquals("true", a.getAttributeNS(androidNs, "exported"))
        assertEquals("android.permission.INTERACT_ACROSS_USERS_FULL", a.getAttributeNS(androidNs, "permission"))
        assertEquals(0, a.getElementsByTagName("intent-filter").length)
        assertEquals(com.shlok.ezer.cap.phone.shell.SystemIntents.OWN_PAGE_CLASS, "com.shlok.ezer" + a.getAttributeNS(androidNs, "name"))
        assertEquals("true", a.getAttributeNS(androidNs, "excludeFromRecents"))
        assertTrue(a.hasAttributeNS(androidNs, "taskAffinity"))
        assertEquals("", a.getAttributeNS(androidNs, "taskAffinity"))
    }

    
    @Test fun mainPageClassNameMatchesMainActivity() {
        assertEquals(com.shlok.ezer.ui.MainActivity::class.java.name, com.shlok.ezer.cap.phone.shell.SystemIntents.MAIN_PAGE_CLASS)
    }

    /** Shizuku creates the class by name and looks for exactly these two constructors. */
    @Test
    fun shizukuCanCreateTheUserServiceByName() {
        val service = com.shlok.ezer.cap.phone.shell.ShizukuShellUserService::class.java
        assertEquals("com.shlok.ezer.cap.phone.shell.ShizukuShellUserService", service.name)
        assertEquals(service.name, com.shlok.ezer.cap.phone.shell.SystemIntents.SHIZUKU_USER_SERVICE_CLASS)
        assertEquals(setOf(emptyList(), listOf(android.content.Context::class.java)), service.constructors.map { it.parameterTypes.toList() }.toSet())
    }

    @Test fun capsuleTileIsBoundOnlyByAndroidQuickSettings() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val services = doc.getElementsByTagName("service")
        val tile = (0 until services.length).map { services.item(it) as Element }
            .single { it.getAttributeNS(androidNs, "name") == ".capsule.CapsuleTileService" }
        assertEquals("false", tile.getAttributeNS(androidNs, "enabled"))
        assertEquals("true", tile.getAttributeNS(androidNs, "exported"))
        assertEquals("@string/capsule_tile_label", tile.getAttributeNS(androidNs, "label"))
        assertEquals("@drawable/ic_notification", tile.getAttributeNS(androidNs, "icon"))
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", tile.getAttributeNS(androidNs, "permission"))
        val actions = tile.getElementsByTagName("action")
        assertEquals(1, actions.length)
        assertEquals("android.service.quicksettings.action.QS_TILE",
            (actions.item(0) as Element).getAttributeNS(androidNs, "name"))
    }

    @Test fun capsuleTileRuntimeKeepsTheSameSystemSafeIcon() {
        val service = com.shlok.ezer.core.RepoSources().findSourceFile("capsule/CapsuleTileService.kt").readText()
        assertTrue(service.contains("Icon.createWithResource(this, DesignR.drawable.ic_notification)"))
        assertTrue(!service.contains("Icon.createWithResource(this, R.mipmap.ic_launcher)"))
    }

    @Test fun capsuleTileLongPressOpensEzerInsteadOfAppDetails() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val activities = doc.getElementsByTagName("activity")
        val main = (0 until activities.length).map { activities.item(it) as Element }
            .single { it.getAttributeNS(androidNs, "name") == ".ui.MainActivity" }
        val filters = main.getElementsByTagName("intent-filter")
        val preferences = (0 until filters.length).map { filters.item(it) as Element }.single { filter ->
            val actions = filter.getElementsByTagName("action")
            (0 until actions.length).any {
                (actions.item(it) as Element).getAttributeNS(androidNs, "name") ==
                    "android.service.quicksettings.action.QS_TILE_PREFERENCES"
            }
        }
        val categories = preferences.getElementsByTagName("category")
        assertTrue((0 until categories.length).any {
            (categories.item(it) as Element).getAttributeNS(androidNs, "name") == "android.intent.category.DEFAULT"
        })
    }

    @Test fun mainActivityAcceptsSingleAndMultipleSharedFiles() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val activities = doc.getElementsByTagName("activity")
        val main = (0 until activities.length).map { activities.item(it) as Element }
            .single { it.getAttributeNS(androidNs, "name") == ".ui.MainActivity" }
        val filters = main.getElementsByTagName("intent-filter")
        for (actionName in listOf("android.intent.action.SEND", "android.intent.action.SEND_MULTIPLE")) {
            val matching = (0 until filters.length).map { filters.item(it) as Element }.filter { filter ->
                val actions = filter.getElementsByTagName("action")
                (0 until actions.length).any { (actions.item(it) as Element).getAttributeNS(androidNs, "name") == actionName }
            }
            assertEquals("Expected one intent-filter for $actionName", 1, matching.size)
            val filter = matching.single()
            val categories = filter.getElementsByTagName("category")
            assertTrue((0 until categories.length).any {
                (categories.item(it) as Element).getAttributeNS(androidNs, "name") == "android.intent.category.DEFAULT"
            })
            val data = filter.getElementsByTagName("data")
            assertTrue((0 until data.length).any {
                (data.item(it) as Element).getAttributeNS(androidNs, "mimeType") == "*/*"
            })
        }
    }

    
    @Test
    fun helperEntryClassExists() {
        val c = Class.forName(com.shlok.ezer.core.device.shell.HelperHandoff.HELPER_CLASS, false, javaClass.classLoader)
        assertTrue(c.methods.any { it.name == "main" && java.lang.reflect.Modifier.isStatic(it.modifiers) })
    }
}
