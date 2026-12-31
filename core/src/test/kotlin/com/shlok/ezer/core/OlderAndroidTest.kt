package com.shlok.ezer.core

import com.shlok.ezer.core.engine.miniapp.MiniAppPackage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File

/**
 * `:core` compiles against the Java of the build machine, so Android lint never sees a call that older phones lack.
 * This test reads the compiled classes and compares every Java call with the list of what came after Android 10.
 */
class OlderAndroidTest {
    private val newer: Set<String> = File("src/test/resources/repo-rules/java-after-android-10.txt").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }.toSet()

    /** Put in by the compiler and turned into plain code by the Android build. */
    private val byTheCompiler = setOf("java/lang/invoke/LambdaMetafactory", "java/lang/invoke/StringConcatFactory")

    @Test
    fun noJavaCallNeedsANewerPhone() {
        val root = File(MiniAppPackage::class.java.protectionDomain.codeSource.location.toURI())
        val classes = root.walkTopDown().filter { it.extension == "class" }.toList()
        assertTrue("Too few classes read (${classes.size} in $root)", classes.size > 1_000)
        val wrong = classes.flatMap { file ->
            file.inputStream().buffered().use { calls(DataInputStream(it)) }
                .filter { (owner, method) -> owner !in byTheCompiler && (owner in newer || "$owner $method" in newer) }
                .map { (owner, method) -> "${file.name}: $owner.$method" }
        }.distinct()
        assertEquals("These calls crash on Android 10:\n" + wrong.joinToString("\n"), emptyList<String>(), wrong)
    }

    @Test
    fun theListKnowsTheUsualTraps() {
        for (trap in listOf("java/io/InputStream readNBytes(I)", "java/util/List removeLast()", "java/nio/file/Path of(Ljava/lang/String;[Ljava/lang/String;)")) {
            assertTrue("$trap is missing", trap in newer)
        }
    }

    /** Owner and `name(parameters)` of every Java method the class file refers to. */
    private fun calls(input: DataInputStream): List<Pair<String, String>> {
        input.skipBytes(8)
        val size = input.readUnsignedShort()
        val texts = arrayOfNulls<String>(size)
        val names = IntArray(size)
        val pairs = arrayOfNulls<Pair<Int, Int>>(size)
        val methods = mutableListOf<Pair<Int, Int>>()
        var i = 1
        while (i < size) {
            when (val tag = input.readUnsignedByte()) {
                1 -> texts[i] = input.readUTF()
                7, 8, 16, 19, 20 -> names[i] = input.readUnsignedShort()
                9, 12, 17, 18 -> pairs[i] = input.readUnsignedShort() to input.readUnsignedShort()
                10, 11 -> methods += input.readUnsignedShort() to input.readUnsignedShort()
                3, 4 -> input.skipBytes(4)
                5, 6 -> { input.skipBytes(8); i++ }
                15 -> input.skipBytes(3)
                else -> error("unknown entry $tag")
            }
            i++
        }
        return methods.mapNotNull { (owner, nameAndType) ->
            val type = texts[names[owner]].orEmpty()
            val (name, shape) = pairs[nameAndType] ?: return@mapNotNull null
            if (type.startsWith("java")) type to texts[name] + texts[shape].orEmpty().substringBefore(')') + ")" else null
        }
    }
}
