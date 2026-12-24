package com.shlok.ezer.browser.ui

import com.shlok.ezer.feature.browser.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.i18n.tr
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import com.shlok.ezer.platform.findActivity
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import com.shlok.ezer.ui.components.EzerDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shlok.ezer.browser.BrowserFavorites
import com.shlok.ezer.browser.ChooserMimeTypes
import com.shlok.ezer.browser.RecentPages
import com.shlok.ezer.browser.SiteLooks
import com.shlok.ezer.browser.StartPageModel
import com.shlok.ezer.browser.UserBrowser
import com.shlok.ezer.browser.AppLinkAsk
import com.shlok.ezer.core.cap.web.WebUrlPolicy
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CoroutineScope

@Composable
fun BrowserScreen(
    browser: UserBrowser,
    onBack: () -> Unit,
    newPageAsk: (Context, CoroutineScope) -> PageAskSlot,
    returnOnClose: Boolean = false,
) {
    val context = LocalContext.current
    var filePickerId by rememberSaveable { mutableStateOf<String?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = filePickerId
        filePickerId = null
        if (id != null) browser.answerFileChooser(id, uri?.let { listOf(it) })
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val id = filePickerId
        filePickerId = null
        if (id != null) browser.answerFileChooser(id, uris)
    }
    var mediaPermissionId by rememberSaveable { mutableStateOf<String?>(null) }
    var locationPermissionId by rememberSaveable { mutableStateOf<String?>(null) }
    val askMediaPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val id = mediaPermissionId
        mediaPermissionId = null
        if (id != null) browser.answerPagePermission(id, granted.isNotEmpty() && granted.values.all { it })
    }
    val askLocationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val id = locationPermissionId
        locationPermissionId = null
        if (id != null) browser.answerGeolocation(id, granted.values.any { it })
    }
    val page by browser.page.collectAsStateWithLifecycle()
    val dialog by browser.dialog.collectAsStateWithLifecycle()
    val notice by browser.notice.collectAsStateWithLifecycle()
    val filePick by browser.filePick.collectAsStateWithLifecycle()
    val pagePermission by browser.pagePermission.collectAsStateWithLifecycle()
    val geoPermission by browser.geoPermission.collectAsStateWithLifecycle()
    val appLink by browser.appLink.collectAsStateWithLifecycle()
    val registry by browser.sites.entries.collectAsStateWithLifecycle()
    val recentPages by browser.recent.entries.collectAsStateWithLifecycle()
    val edits by browser.favorites.edits.collectAsStateWithLifecycle()
    val bookmarks by browser.bookmarks.entries.collectAsStateWithLifecycle()
    val looks by browser.looks.entries.collectAsStateWithLifecycle()
    val tabs by browser.tabs.collectAsStateWithLifecycle()
    val find by browser.find.collectAsStateWithLifecycle()
    val fullscreen by browser.fullscreen.collectAsStateWithLifecycle()
    val searchEngines by browser.searchEngine.choices.collectAsStateWithLifecycle()
    val activity = remember(context) { context.findActivity() }
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    var bookmarksOpen by rememberSaveable { mutableStateOf(false) }
    var downloadsOpen by rememberSaveable { mutableStateOf(false) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var tabsOpen by rememberSaveable { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var clearOpen by rememberSaveable { mutableStateOf(false) }

    val face = remember(looks) { { host: String -> SiteLooks.faceOf(host, looks, browser.looks::iconFile) } }
    val favorites = remember(edits, registry) { BrowserFavorites.combine(edits, registry) }
    val allRecent = remember(recentPages, looks, searchEngines) { StartPageModel.recentRows(recentPages, { face(it).name }, searchEngines.all) }
    val recent = remember(allRecent) { allRecent.take(RecentPages.START_LIMIT) }
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    val scope = rememberCoroutineScope()
    val ask = remember(browser) { newPageAsk(context, scope) }
    val pageUrl = page?.url
    LaunchedEffect(pageUrl) { ask.onPage(pageUrl) }
    LaunchedEffect(filePick, filePickerId) {
        val request = filePick ?: return@LaunchedEffect
        if (filePickerId != null || request.started || browser.filePick.value?.id != request.id) return@LaunchedEffect
        request.started = true
        filePickerId = request.id
        val params = request.params
        val types = chooserMimeTypes(params)
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) pickFiles.launch(types) else pickFile.launch(types)
    }

    val place = remember(browser, activity) { browser.newHost(activity ?: context.applicationContext) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(browser, place, lifecycle) {
        browser.openHost(place)
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) browser.hostStarted(place) }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            browser.closeHost(place, keepPage = activity?.isChangingConfigurations == true)
        }
    }
    BackHandler(enabled = page != null || tabs.isNotEmpty()) {
        if (!browser.systemBack(closeTab = returnOnClose)) onBack()
    }
    BackHandler(enabled = find.active) { browser.stopFind() }
    LaunchedEffect(notice) {
        notice?.let {
            toast(it)
            browser.noticeShown()
        }
    }

    PageBackground {
        val p = page
        if (p == null) {
            LaunchedEffect(Unit) { moreOpen = false }
            BrowserStart(
                sites = favorites, recent = recent, face = face,
                onBack = { if (!browser.systemBack(closeTab = false)) onBack() },
                onSubmit = { input -> browser.submit(input)?.let(toast) },
                onOpenUrl = { url -> browser.open(url)?.let(toast) },
                onOpenSite = { site -> browser.openFavorite(site)?.let(toast) },
                onRemoveSite = { site ->
                    browser.favorites.remove(site.host)
                    toast(tr(R.string.browser_removed, face(site.host).name))
                },
                onAddHint = { toast(BROWSER_ADD_HINT) },
                onClearRecent = browser.recent::clear,
                bookmarks = bookmarks,
                onOpenBookmark = { b -> browser.open(b.url)?.let(toast) },
                onShowBookmarks = { bookmarksOpen = true },
                onDownloads = { downloadsOpen = true },
                tabsCount = tabs.size,
                onMenu = { menuOpen = true },
                onHistory = { historyOpen = true },
                engine = searchEngines.selected,
                custom = searchEngines.custom,
                onPickEngine = browser.searchEngine::set,
                onAddEngine = browser.searchEngine::addCustom,
                onRemoveEngine = { browser.searchEngine.removeCustom(it.id) },
            )
        } else {
            val host = WebUrlPolicy.host(p.url)
            val loginBanner = p.loginFor != null && !BrowserFavorites.loggedIn(registry, p.loginFor)
            Column(Modifier.fillMaxSize()) {
                BrowserPageBar(
                    p, host?.let(face),
                    onClose = browser::closeActiveTab,
                    onSubmit = { input -> browser.submit(input)?.let(toast) },
                    onReload = browser::reload, onStop = browser::stop,
                    engines = searchEngines.all,
                )
                if (find.active) {
                    BrowserFindBar(
                        find, browser::setFindQuery,
                        onPrev = { browser.findNext(false) }, onNext = { browser.findNext(true) }, onClose = browser::stopFind,
                    )
                }
                if (loginBanner) LoginBanner(desktop = p.desktop, onDone = browser::confirmLogin)
                val barOnly = ask.barOnly
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        factory = { ctx ->
                            PageFrame(ctx, onTouch = ask::touched, onAsk = { done ->
                                browser.readSelection { text ->
                                    done()
                                    text?.let(ask::askAbout)
                                }
                            }).also { browser.setContainer(place, it) }
                        },
                        modifier = Modifier.fillMaxSize().testTag("browser-page"),
                        onRelease = { browser.setContainer(place, null) },
                    )
                    with(ask) { Overlay(site = host?.let { face(it).name } ?: p.url, pageTitle = p.title) }
                }
                if (barOnly && p.loginFor == null) ask.Bar(Modifier.imePadding())
                BrowserToolbar(
                    p, onBackPage = browser::back, onForward = browser::forward, onHome = browser::closeActiveTab,
                    onShare = { share(context, p.url, p.title)?.let(toast) },
                    onMore = { moreOpen = true },
                )
            }
            if (moreOpen) {
                val favorite = host != null && BrowserFavorites.contains(favorites, host)
                val bookmarked = bookmarks.any { it.url.trim().substringBefore('#') == p.url.trim().substringBefore('#') }
                BrowserMoreSheet(
                    face = host?.let(face), host = host, favorite = favorite, desktop = p.desktop,
                    onDismiss = { moreOpen = false },
                    onReload = browser::reload,
                    onCopy = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(p.title.ifBlank { p.url }, p.url))
                        toast(tr(R.string.browser_link_copied))
                    },
                    onOpenOutside = { openOutside(context, p.url)?.let(toast) },
                    bookmarked = bookmarked,
                    onToggleBookmark = {
                        if (bookmarked) {
                            browser.bookmarks.remove(p.url)
                            toast(tr(R.string.browser_unbookmarked))
                        } else if (browser.bookmarks.add(p.url, p.title)) {
                            toast(tr(R.string.browser_bookmarked))
                        }
                    },
                    onDownloads = { downloadsOpen = true },
                    onToggleFavorite = {
                        if (host == null) return@BrowserMoreSheet
                        if (favorite) {
                            browser.favorites.remove(host)
                            toast(tr(R.string.browser_unfavorited))
                        } else {
                            browser.favorites.add(host)
                            toast(tr(R.string.browser_favorited))
                        }
                    },
                    onToggleDesktop = {
                        browser.setDesktop(!p.desktop)
                        toast(if (p.desktop) tr(R.string.browser_switched_mobile) else tr(R.string.browser_switched_desktop))
                    },
                    onTabs = { tabsOpen = true },
                    tabsCount = tabs.size,
                    onHistory = { historyOpen = true },
                    onFind = browser::startFind,
                    onClearData = { clearOpen = true },
                )
            }
        }
    }

    if (bookmarksOpen) {
        BookmarksSheet(
            bookmarks = bookmarks, face = face,
            onDismiss = { bookmarksOpen = false },
            onOpen = { b -> bookmarksOpen = false; browser.open(b.url)?.let(toast) },
            onRemove = { b -> browser.bookmarks.remove(b.url); toast(tr(R.string.browser_unbookmarked)) },
            onRename = { b, title -> browser.bookmarks.rename(b.url, title) },
        )
    }
    if (downloadsOpen) {
        DownloadsSheet(browser.downloads, onDismiss = { downloadsOpen = false })
    }
    val askingAndroid = mediaPermissionId != null || locationPermissionId != null
    pagePermission?.takeUnless { askingAndroid }?.let { req ->
        WebPermissionDialog(
            site = req.origin,
            what = mediaPermissionText(req.value.resources),
            onAllow = allow@{
                if (mediaPermissionId != null || locationPermissionId != null) return@allow
                if (browser.pagePermission.value?.id != req.id) return@allow
                val missing = mediaAndroidPermissions(req.value.resources)
                    .filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isEmpty()) browser.answerPagePermission(req.id, true) else {
                    mediaPermissionId = req.id
                    askMediaPermissions.launch(missing.toTypedArray())
                }
            },
            onDeny = { browser.answerPagePermission(req.id, false) },
        )
    }
    geoPermission?.takeUnless { askingAndroid || pagePermission != null }?.let { req ->
        WebPermissionDialog(
            site = req.origin,
            what = tr(R.string.browser_permission_location),
            onAllow = allow@{
                if (mediaPermissionId != null || locationPermissionId != null) return@allow
                if (browser.geoPermission.value?.id != req.id) return@allow
                val missing = LOCATION_PERMISSIONS.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isEmpty()) browser.answerGeolocation(req.id, true) else {
                    locationPermissionId = req.id
                    askLocationPermission.launch(missing.toTypedArray())
                }
            },
            onDeny = { browser.answerGeolocation(req.id, false) },
        )
    }
    appLink?.let { ask ->
        AppLinkDialog(ask, onOpen = { browser.answerAppLink(ask.id, true) }, onCancel = { browser.answerAppLink(ask.id, false) })
    }
    if (menuOpen) {
        BrowserMenuSheet(
            tabsCount = tabs.size,
            onDismiss = { menuOpen = false },
            onTabs = { menuOpen = false; tabsOpen = true },
            onHistory = { menuOpen = false; historyOpen = true },
            onClearData = { menuOpen = false; clearOpen = true },
        )
    }
    if (tabsOpen) {
        TabsSheet(
            tabs = tabs,
            onDismiss = { tabsOpen = false },
            onSelect = { id -> tabsOpen = false; browser.selectTab(id) },
            onClose = browser::closeTab,
            onNew = { tabsOpen = false; browser.newTab() },
        )
    }
    if (historyOpen) {
        HistorySheet(
            pages = allRecent, now = System.currentTimeMillis(),
            onDismiss = { historyOpen = false },
            onOpen = { r -> historyOpen = false; browser.open(r.url)?.let(toast) },
            onRemove = { r -> browser.recent.remove(r.url) },
            onClear = browser.recent::clear,
        )
    }
    if (clearOpen) {
        ClearDataSheet(onDismiss = { clearOpen = false }) { history, siteData, cache ->
            browser.clearBrowsingData(history, siteData, cache)
            clearOpen = false
            toast(tr(R.string.browser_data_cleared))
        }
    }

    fullscreen?.let { f ->
        key(f) {
            Dialog(
                onDismissRequest = { browser.exitFullscreen() },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                val view = LocalView.current
                val controller = remember(view) { ViewCompat.getWindowInsetsController(view) }
                DisposableEffect(view) {
                    controller?.hide(WindowInsetsCompat.Type.systemBars())
                    controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
                }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(
                        factory = { ctx ->
                            FrameLayout(ctx).also {
                                (f.view.parent as? ViewGroup)?.removeView(f.view)
                                it.addView(f.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { it.removeView(f.view) },
                    )
                }
            }
        }
    }

    dialog?.let { d -> PageDialogBox(d, browser::answerDialog) }
}

private val LOCATION_PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

private fun mediaAndroidPermissions(resources: Array<String>): List<String> = buildList {
    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in resources) add(Manifest.permission.RECORD_AUDIO)
    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in resources) add(Manifest.permission.CAMERA)
}

private fun mediaPermissionText(resources: Array<String>): String = when {
    PermissionRequest.RESOURCE_AUDIO_CAPTURE in resources && PermissionRequest.RESOURCE_VIDEO_CAPTURE in resources ->
        tr(R.string.browser_permission_camera_mic)
    PermissionRequest.RESOURCE_VIDEO_CAPTURE in resources -> tr(R.string.browser_permission_camera)
    else -> tr(R.string.browser_permission_microphone)
}

private fun chooserMimeTypes(params: WebChromeClient.FileChooserParams): Array<String> =
    ChooserMimeTypes.of(params.acceptTypes.toList()) { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }.toTypedArray()

@Composable
private fun WebPermissionDialog(site: String, what: String, onAllow: () -> Unit, onDeny: () -> Unit) {
    EzerDialog(
        onDismissRequest = onDeny,
        title = { Text(site) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr(R.string.browser_permission_ask))
                Text(what, style = EzerType.BodyStrong)
            }
        },
        confirmButton = { TextButton(onClick = onAllow) { Text(tr(R.string.browser_permission_allow)) } },
        dismissButton = { TextButton(onClick = onDeny) { Text(tr(R.string.browser_permission_block)) } },
    )
}

@Composable
private fun AppLinkDialog(ask: AppLinkAsk, onOpen: () -> Unit, onCancel: () -> Unit) {
    EzerDialog(
        onDismissRequest = onCancel,
        title = { Text(ask.appName?.let { tr(R.string.browser_app_link_ask_named, it) } ?: tr(R.string.browser_app_link_ask_any)) },
        text = { Text(tr(if (ask.store) R.string.browser_app_link_store_body else R.string.browser_app_link_body)) },
        confirmButton = { TextButton(onClick = onOpen) { Text(tr(R.string.browser_app_link_open)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(tr(DesignR.string.cancel)) } },
    )
}

private fun share(context: Context, url: String, title: String): String? {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    if (title.isNotBlank()) send.putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TITLE, title)
    return try {
        context.startActivity(Intent.createChooser(send, null))
        null
    } catch (e: ActivityNotFoundException) {
        tr(R.string.browser_no_share_app)
    }
}

private fun openOutside(context: Context, url: String): String? = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    null
} catch (e: ActivityNotFoundException) {
    tr(R.string.browser_no_other_browser)
}

@Composable
private fun PageDialogBox(d: PageDialog, answer: (Boolean, String?) -> Unit) {
    var input by remember(d) { mutableStateOf(d.defaultText.orEmpty()) }
    val leave = d.kind == PageDialog.BEFORE_UNLOAD
    EzerDialog(
        onDismissRequest = { answer(false, null) },
        title = { Text(if (leave) tr(R.string.browser_leave_q) else tr(R.string.browser_page_says)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (d.message.isNotBlank()) Text(d.message)
                if (leave && d.message.isBlank()) Text(tr(R.string.browser_leave_body))
                if (d.kind == PageDialog.PROMPT) EzerTextField(input, { input = it }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton({ answer(true, if (d.kind == PageDialog.PROMPT) input else null) }) { Text(if (leave) tr(R.string.browser_leave) else tr(DesignR.string.ok_yes)) }
        },
        dismissButton = if (d.kind == PageDialog.ALERT) null else ({ TextButton({ answer(false, null) }) { Text(tr(DesignR.string.cancel)) } }),
    )
}
