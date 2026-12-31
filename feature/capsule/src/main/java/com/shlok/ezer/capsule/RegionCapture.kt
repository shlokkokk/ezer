package com.shlok.ezer.capsule

import android.graphics.Bitmap
import android.view.Gravity
import android.widget.Toast
import com.shlok.ezer.cap.phone.a11y.MainScreenCapture
import com.shlok.ezer.cap.phone.a11y.OverlayConceal
import com.shlok.ezer.cap.phone.a11y.OverlayPlacement
import com.shlok.ezer.cap.phone.a11y.OverlayWindow
import com.shlok.ezer.cap.phone.a11y.PhoneOcr
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.capsule.CapsuleController.Companion.TAG
import com.shlok.ezer.capsule.region.RegionBitmap
import com.shlok.ezer.capsule.region.RegionCaptureAttach
import com.shlok.ezer.capsule.region.RegionCaptureOverlay
import com.shlok.ezer.capsule.region.RegionDelivery
import com.shlok.ezer.capsule.region.RegionEdit
import com.shlok.ezer.capsule.region.RegionInputState
import com.shlok.ezer.capsule.region.RegionText
import com.shlok.ezer.capsule.region.regionCaptureFinish
import com.shlok.ezer.capsule.region.regionDelivery
import com.shlok.ezer.capsule.region.regionInputAfter
import com.shlok.ezer.capsule.region.spansOf
import com.shlok.ezer.core.engine.screen.user.CapturedScreen
import com.shlok.ezer.core.engine.screen.user.UserScreen
import com.shlok.ezer.core.engine.screen.user.UserScreenText
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.media.BitmapImageOps
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.strings.data
import com.shlok.ezer.ui.components.screenThumbnail
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.animationsOff
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

internal fun CapsuleController.startRegionCapture() {
    if (capturing) return
    capturing = true
    val snapshot = inputUi
    scope.launch { runRegionCapture(snapshot, into = null) }
}

internal suspend fun CapsuleController.runRegionCapture(snapshot: CardInputUi, into: CardView.Chat?) {
    val job = currentCoroutineContext().job
    regionSession.begin(job)
    var conceal: OverlayConceal? = null
    var bitmap: Bitmap? = null
    var pending: PendingScreen? = null
    var confirmed = false
    try {
        val fresh = takeFreshShot(keepHidden = true)
        if (fresh != null) {
            conceal = fresh.conceal
            when (val shot = fresh.shot) {
                is ScreenAccessibility.MainShot.Failed -> EzerLog.w(TAG, "region screenshot failed: ${shot.code}")
                is ScreenAccessibility.MainShot.Secure -> {
                    pending = blockedScreen(fresh)
                    confirmed = true
                }
                is ScreenAccessibility.MainShot.Ok -> {
                    val bmp = shot.bitmap
                    bitmap = bmp
                    if (BitmapImageOps.isMostlyBlack(bmp)) {
                        bmp.recycle()
                        bitmap = null
                        pending = blockedScreen(fresh)
                        confirmed = true
                    } else {
                        val screenW = fresh.area.width.takeIf { it > 0 } ?: bmp.width
                        val screenH = fresh.area.height.takeIf { it > 0 } ?: bmp.height
                        val snap = fresh.read?.let { MainScreenCapture.snapshot(it, screenW, screenH) }
                        val edit = editRegion(bmp, fresh.area.insetTop, fresh.area.insetBottom)
                        val crop = edit?.crop
                        val delivery = regionDelivery(edit)
                        if (delivery == RegionDelivery.Restore || edit == null || crop == null) {
                            confirmed = false
                        } else if (fresh.sources.any { !com.shlok.ezer.settings.AppAccessStore.of(context).current().canShare(it) }) {
                            Toast.makeText(context, S.data.appaccessShareExpired, Toast.LENGTH_SHORT).show()
                            confirmed = false
                        } else {
                            val recognized = if (snap != null && UserScreenText.needsOcr(snap)) recognizeRegion(bmp) else null
                            val spans = spansOf(
                                fresh.read?.entries?.map { it.element }.orEmpty(),
                                screenW, screenH, recognized, bmp.width, bmp.height,
                            )
                            val captured = withContext(Dispatchers.Default) { encodeRegion(bmp, edit, spans, fresh) }
                            val thumb = captured.jpeg?.let { bytes -> withContext(Dispatchers.Default) { screenThumbnail(bytes) } }
                            pending = PendingScreen(captured, thumb)
                            confirmed = true
                        }
                    }
                }
            }
        }
    } finally {
        regionSession.finished(job)
        bitmap?.let { if (!it.isRecycled) it.recycle() }
        conceal?.restore()
        capturing = false
        syncWindowVisibility()
        syncPanelWindow()
    }
    val finish = regionCaptureFinish(fromAskScreen = into != null, confirmed = confirmed, cardOpen = expanded, inputOpen = snapshot.open)
    when (finish.attach) {
        RegionCaptureAttach.OpenTarget -> {
            val target = into ?: return
            pinned = target
            open()
            refresh()
            inputUi = inputUi.copy(open = false, screen = pending)
            if (confirmed) {
                flash++
                wake()
            }
        }
        RegionCaptureAttach.StageOnCard -> {
            if (pending != null && pending.shot.screen.blocked) {
                inputUi = snapshot.copy(open = false, screen = pending)
            } else {
                restoreRegionInput(snapshot, pending)
            }
            if (confirmed) {
                flash++
                wake()
            }
        }
        RegionCaptureAttach.RestoreCard -> restoreRegionInput(snapshot, null)
        RegionCaptureAttach.None -> Unit
    }
    if (finish.reopenInput) openInput()
    refresh()
}

internal fun CapsuleController.restoreRegionInput(snapshot: CardInputUi, pending: PendingScreen?) {
    val previous = if (snapshot.screen != null) PREVIOUS_SCREEN else null
    val replacement = if (pending != null) REGION_SCREEN else null
    val after = regionInputAfter(RegionInputState(snapshot.draft, snapshot.open, previous), replacement)
    val screen = if (after.screenToken == REGION_SCREEN) pending else snapshot.screen
    inputUi = snapshot.copy(draft = after.draft, open = false, screen = screen)
}

private fun CapsuleController.blockedScreen(fresh: FreshShot): PendingScreen {
    val pkg = fresh.read?.topPackage
    val shot = CapturedScreen(null, UserScreen("", System.currentTimeMillis(), pkg, pkg?.let { appLabel(it) }, blocked = true), fresh.sources)
    return PendingScreen(shot, null)
}

private suspend fun recognizeRegion(bmp: Bitmap): List<VisibleTextLine>? = withContext(Dispatchers.Default) {
    val copy = runCatching { bmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return@withContext null
    readOcr(copy)
}

private suspend fun readOcr(copy: Bitmap): List<VisibleTextLine>? = try {
    PhoneOcr.read(copy)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    EzerLog.w(TAG, "region text recognition failed", e)
    null
}

private fun CapsuleController.encodeRegion(
    bitmap: Bitmap,
    edit: RegionEdit,
    spans: List<com.shlok.ezer.capsule.region.RegionSpan>,
    fresh: FreshShot,
): CapturedScreen {
    val cropped = RegionBitmap.render(bitmap, edit.crop, edit.marks)
    try {
        val jpeg = RegionBitmap.jpeg(cropped)
        val (lines, fromOcr) = RegionText.apply(spans, edit.marks, edit.crop)
        val pkg = fresh.read?.topPackage
        return CapturedScreen(
            jpeg,
            UserScreen("", System.currentTimeMillis(), pkg, pkg?.let { appLabel(it) }, lines = lines, fromOcr = fromOcr),
            fresh.sources,
        )
    } finally {
        if (!cropped.isRecycled) cropped.recycle()
    }
}

private suspend fun CapsuleController.editRegion(bitmap: Bitmap, insetTop: Int, insetBottom: Int): RegionEdit? =
    suspendCancellableCoroutine { cont ->
        val host = windowOn?.overlays()
        if (host == null) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        var window: OverlayWindow? = null
        fun finish(result: RegionEdit?, rotated: Boolean) {
            if (!cont.isActive) return
            val w = window
            window = null
            w?.close()
            if (rotated) Toast.makeText(context, S.capsule.regionCaptureRotated, Toast.LENGTH_SHORT).show()
            cont.resume(result)
        }
        val opened = host.open(OverlayPlacement(Gravity.TOP or Gravity.START), secure = true) {
            EzerTheme(appearance = com.shlok.ezer.settings.rememberAppearance(), reduceMotion = animationsOff(context)) {
                RegionCaptureOverlay(
                    bitmap = bitmap,
                    insetTopPx = insetTop,
                    insetBottomPx = insetBottom,
                    onCancel = { finish(null, false) },
                    onConfirm = { finish(it, false) },
                    onRotated = { finish(null, true) },
                    onIme = { show -> window?.setFocusable(true, showIme = show) },
                )
            }
        }
        if (opened == null) {
            if (cont.isActive) cont.resume(null)
            return@suspendCancellableCoroutine
        }
        window = opened
        regionSession.attach { opened.close() }
        opened.setFullScreen(true)
        opened.fillContent()
        opened.setFocusable(true, showIme = false)
        opened.onBack { finish(null, false) }
        cont.invokeOnCancellation { opened.close() }
    }

private const val PREVIOUS_SCREEN = "previous"
private const val REGION_SCREEN = "region"
