package com.shlok.ezer.ui.gallery

import androidx.compose.ui.test.SemanticsNodeInteraction
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File

/** Saves a picture to look at in `build/looks` of the module. It is never compared with an earlier one, so it cannot fail a test. */
@OptIn(ExperimentalRoborazziApi::class)
fun SemanticsNodeInteraction.saveLook(name: String) =
    captureRoboImage(File("build/looks/$name.png"), RoborazziOptions(taskType = RoborazziTaskType.Record))
