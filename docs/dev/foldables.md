# Foldable support

The main UI and the standalone file viewer lay out by the window's available space and the separating fold reported by Jetpack WindowManager. When the window is not split by a fold and uses a single pane, system bars and the keyboard are handled by the original page.

| Window | Layout |
| --- | --- |
| Available width under 640dp or height under 480dp | The original single-pane pages and chat drawer |
| Available width ≥ 640dp and height ≥ 480dp | Conversation list on the left; on the right, the chat, or the scheduled tasks or browser selected in the sidebar. The divider can be dragged, with at least 280dp on the left and 320dp on the right |
| One vertical separating hinge, at least 280dp and 360dp on each side, height ≥ 480dp | The hinge is a fixed boundary, including zero-width folds |
| Horizontal half fold, multiple hinges, or one side of the hinge too narrow | Laid out in the largest complete area |

**Live view.** The two-pane chat puts the running screen on the left. The menu switches back to the conversation list, and "View screen" in the list brings the preview back. The phone's virtual display adjusts to the space available to the preview, changing size, density and the receiving Surface on the same displayId. The long edge is at most 2048px, and the preview rotates with the app and scales proportionally to at most 720px on the short edge. A newly created regular background display uses the main screen size, with a preview short edge of at most 360px. Web pages keep the browser's own viewport policy.

**Control.** Tap the status at the top, or tap the screen during automation for the first time, to request control. When the current action finishes, taps, swipes, Back and input inside the view go to this run's target. Tap the top status again to hand control back, and Ezer observes again before continuing. Old coordinates are rejected after a resize. On a narrow window the floating mini window is used, and a task that was taken over can also be handed back with "Continue" in the chat.

**Regression checks.** JVM tests cover size breakpoints, hinges, coordinate conversion and mutual exclusion of control. On an unfolded device, `SidebarDestinationsDeviceTest` covers sidebar navigation and switching between narrow and wide windows, and `InlineScreenControlDeviceTest` verifies dragging the divider, keeping the displayId, tap input and handing back on a real virtual display. The latter needs a connected phone helper and the accessibility service, and verifies input with a native page bundled in the test package.

**Physical posture acceptance.** `PhysicalFoldDeviceTest` is skipped by default and runs only when `physicalFold=true` is passed explicitly. It applies to devices whose `dumpsys device_state` names the physical postures `OPENED`, `CLOSED` and `HALF_OPENED`. Start unfolded in landscape, then follow the prompts in `adb logcat -s PhysicalFoldCheck`: close and unlock the cover screen, hold a half fold at about 90 degrees, then unfold in landscape again; each posture waits at most three minutes. The test keeps an unsent draft and checks a single pane on the cover screen, that the title and input stay clear of the hinge when half folded, and that two panes return after unfolding. It reads the physical state, rejects state overrides and never calls simulated fold commands. Screenshots go to `fold-verification/` in the app's external files directory.

```sh
adb shell am instrument -w -r --no-window-animation \
  -e physicalFold true \
  -e class com.shlok.ezer.ui.PhysicalFoldDeviceTest \
  com.shlok.ezer.test/androidx.test.runner.AndroidJUnitRunner
```
