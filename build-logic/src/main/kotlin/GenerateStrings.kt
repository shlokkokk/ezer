import java.io.File
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/** Turns the English texts of a module into Kotlin, and stops the build when one of them is wrong. */
@CacheableTask
abstract class GenerateStrings : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val texts: RegularFileProperty

    /** What the texts are called in code: `about` for `:feature:about`. */
    @get:Input
    abstract val module: Property<String>

    /** The language packs that come with the app. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val packs: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val folder: DirectoryProperty

    /** The same texts for the app itself: it translates them, and knows which translations are out of date. */
    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    /** What Android shows without starting the app: the name of the tile, the description of the accessibility service. */
    @get:OutputDirectory
    abstract val resources: DirectoryProperty

    @TaskAction
    fun generate() {
        val source = texts.get().asFile
        val file = try {
            StringsFile.read(source.path, source.readText(Charsets.UTF_8))
        } catch (e: StringsFileException) {
            throw GradleException("Wrong texts:\n${e.message}")
        }
        val out = folder.get().asFile
        out.deleteRecursively()
        out.resolve("com/shlok/ezer/strings").apply { mkdirs() }.resolve("Strings_${module.get()}.kt").writeText(file.toKotlin(module.get()), Charsets.UTF_8)
        val list = assets.get().asFile
        list.deleteRecursively()
        list.resolve("texts").apply { mkdirs() }.resolve("${module.get()}.json").writeText(file.toJson(), Charsets.UTF_8)
        val values = resources.get().asFile
        values.deleteRecursively()
        values.mkdirs()
        fun write(name: String, content: String?) {
            if (content != null) values.resolve(name).apply { mkdirs() }.resolve("strings_from_yaml.xml").writeText(content, Charsets.UTF_8)
        }
        write("values", file.toResources(module.get()))
        packs.files.filter { it.extension == "json" }.forEach { pack ->
            write("values-b+" + pack.nameWithoutExtension.replace('-', '+'), file.toResources(module.get(), lines(pack)))
        }
    }

    /** JSON is YAML too. Whether a line is good is checked by `LanguagePacksInRepoTest`. */
    private fun lines(pack: File): Map<String, String> {
        val root = Load(LoadSettings.builder().build()).loadFromString(pack.readText(Charsets.UTF_8)) as Map<*, *>
        return (root["lines"] as Map<*, *>).entries.associate { (id, line) -> id as String to (line as Map<*, *>)["text"] as String }
    }
}
