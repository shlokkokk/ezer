package com.shlok.ezer.miniapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlDbContract
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AndroidSqlContractTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = AndroidSqlOpener.open(file, readOnly)
}
