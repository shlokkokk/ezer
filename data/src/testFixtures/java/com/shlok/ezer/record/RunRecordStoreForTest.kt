package com.shlok.ezer.record

import java.io.File

/** A run record store in a plain folder that keeps screenshots as they are, for tests in other modules. */
fun runRecordStoreForTest(filesDir: File, keep: Int = 30, clock: () -> Long): RunRecordStore =
    RunRecordStore(filesDir, { null }, keep, clock) { it }
