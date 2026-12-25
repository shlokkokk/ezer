package com.shlok.ezer.core.cap.sandbox

import com.shlok.ezer.core.sandbox.SandboxPort
import java.io.File
import java.nio.file.Files

class FakeSandboxContractTest : SandboxPathContract() {
    private val outside: File = Files.createTempDirectory("contract-outside").toFile()
    override fun sandbox(): SandboxPort = FakeSandbox()
    override fun outsideDir(): File = outside
}
