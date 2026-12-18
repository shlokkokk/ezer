# Task playback: the detail page between a tap and Back must stay visible

Signal: a tap on a list is followed by Back, but playback shows the list twice in a row; or the tap circle appears on the page after Back. Picking one image per round loses both the result frame and the origin of the marker, and batched actions can share a round.

Fix: link the source frame, result frame and error by the actual call ID. When both frames exist, show them in order; markers belong only to the source frame. Report evidence locates the result screenshot by observation and call ID. The element center is only an approximate position, and a semantic scroll can only show direction. When an old record has only screenshots, do not infer the touch point. Frames that were never captured and referenced files that were lost are handled separately.

Verification scope: the original change was reproduced and verified on one phone for the detail page, the red circle and swipes. After the split, `PlaybackTest`, `TaskReportViewModelTest` and `TaskPlaybackActionsTest` check the event-to-frame linking; unit tests cannot prove that the estimated element position on a given device matches the real touch point.
