package com.shlok.ezer.proactive

import com.shlok.ezer.core.engine.proactive.NoticeJournal
import com.shlok.ezer.core.engine.proactive.NoticeJournalData
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.settings.KeyCipher
import java.io.File
import java.io.IOException

class NoticeJournalFile(dir: File, private val cipher: KeyCipher, private val clock: () -> Long = System::currentTimeMillis) : NoticeJournalStore {
    private val poolDir = File(dir, "proactive")
    private val file = File(poolDir, FILE)
    private val tmp = File(poolDir, "$FILE.tmp")

    
    @Synchronized
    override fun load(): NoticeJournalData? {
        if (!file.exists()) return null
        val data = try {
            StoreCodec.read(file.readBytes(), cipher, NoticeJournalData.serializer(), VERSION)
        } catch (e: Exception) {
            if (clock() - file.lastModified() > NoticeJournal.KEEP_MS) wipe()
            throw e
        }
        if (data == null) wipe()
        return data
    }

    @Synchronized
    override fun save(data: NoticeJournalData) {
        poolDir.mkdirs()
        val bytes = cipher.encrypt(StoreCodec.write(NoticeJournalData.serializer(), data, VERSION))
        AtomicFiles.write(file, bytes, durable = true, temp = tmp)
    }

    
    @Synchronized
    override fun wipe() {
        for (f in listOf(file, tmp)) if (f.exists() && !f.delete()) throw IOException("could not delete ${f.name}")
    }

    companion object {
        
        const val VERSION = 1
        const val FILE = "journal.bin"
        const val KEY_ALIAS = "ezer-proactive-journal"
    }
}
