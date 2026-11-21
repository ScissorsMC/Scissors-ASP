import io.papermc.paperweight.core.tasks.CheckoutRepo
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.process.ExecOperations

plugins {
    id("io.papermc.paperweight.patcher") version "2.0.0-beta.24"
}

paperweight {
    filterPatches = false

    // The upstream name must match ASP's fork name ("aspaper" in aspaper-server/build.gradle.kts): paperweight-core
    // resolves every non-active fork's root to upstreams/<fork name>, which is where this upstream checkout lands.
    upstreams.register("aspaper") {
        repo = github("InfernalSuite", "AdvancedSlimePaper")
        ref = providers.gradleProperty("aspRef")

        patchFile {
            path = "aspaper-server/build.gradle.kts"
            outputFile = file("scissors-server/build.gradle.kts")
            patchFile = file("scissors-server/build.gradle.kts.patch")
        }
        patchFile {
            path = "aspaper-api/build.gradle.kts"
            outputFile = file("scissors-api/build.gradle.kts")
            patchFile = file("scissors-api/build.gradle.kts.patch")
        }
        patchRepo("paperApi") {
            upstreamPath = "paper-api"
            excludes = setOf("build.gradle.kts")
            patchesDir = file("scissors-api/paper-patches")
            outputDir = file("paper-api")
        }
        patchFile {
            path = "aspaper-checkstyle/build.gradle.kts"
            outputFile = file("aspaper-checkstyle/build.gradle.kts")
            patchFile = file("aspaper-checkstyle/build.gradle.kts.patch")
        }
        patchRepo("paperCheckstyle") {
            upstreamPath = "paper-checkstyle"
            excludes = setOf("build.gradle.kts")
            patchesDir = file("scissors-api/paper-checkstyle-patches")
            outputDir = file("paper-checkstyle")
        }
        patchRepo("paperCheckstyleConfig") {
            upstreamPath = ".checkstyle"
            patchesDir = file("scissors-api/paper-checkstyle-config-patches")
            outputDir = file(".checkstyle")
        }
        // ASP's aspaper modules depend on its slime `api` and `core` projects. The paperweight patch config below
        // materializes both upstream-owned projects without renaming them to Scissors. Their build scripts are
        // patched to stand alone because the upstream versions rely on ASP's buildSrc convention plugins.
        patchFile {
            path = "api/build.gradle.kts"
            outputFile = file("api/build.gradle.kts")
            patchFile = file("api/build.gradle.kts.patch")
        }
        patchDir("aspApi") {
            upstreamPath = "api"
            excludes = setOf("build.gradle.kts")
            patchesDir = file("scissors-api/asp-api-patches")
            outputDir = file("asp-api")
        }
        patchFile {
            path = "core/build.gradle.kts"
            outputFile = file("core/build.gradle.kts")
            patchFile = file("core/build.gradle.kts.patch")
        }
        patchDir("aspServer") {
            upstreamPath = "aspaper-server/src"
            patchesDir = file("scissors-server/asp-server-patches")
            outputDir = file("asp-server")
        }
        patchDir("aspCore") {
            upstreamPath = "core"
            excludes = setOf("build.gradle.kts")
            patchesDir = file("scissors-server/asp-core-patches")
            outputDir = file("asp-core")
        }
    }
}

// Rebase ASP's server build patch for Paper's Checkstyle changes.
interface AspPatchServices {
    @get:Inject
    val exec: ExecOperations
}

val aspPatchServices = objects.newInstance<AspPatchServices>()
val aspCheckstylePatch = layout.projectDirectory.file("build-data/asp-checkstyle.patch")
tasks.withType<CheckoutRepo>().configureEach {
    if (name == "checkoutAspaperRepo") {
        val patch = aspCheckstylePatch.asFile
        val execOperations = aspPatchServices.exec
        val checkout = outputDir
        inputs.file(patch)
        doLast {
            execOperations.exec {
                workingDir(checkout.get().asFile)
                commandLine(
                    "git", "apply", "--whitespace=nowarn",
                    "--include=aspaper-server/build.gradle.kts.patch",
                    patch.absolutePath
                )
            }
        }
    }
}

subprojects {
    apply(plugin = "java-library")
    apply(plugin = "maven-publish")

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion = JavaLanguageVersion.of(25)
        }
    }
}

val paperMavenPublicUrl = "https://repo.papermc.io/repository/maven-public/"

subprojects {
    tasks.withType<JavaCompile>().configureEach {
        options.encoding = Charsets.UTF_8.name()
        options.release = 25
        options.isFork = true
        options.compilerArgs.addAll(listOf("-Xlint:-deprecation", "-Xlint:-removal"))
    }
    tasks.withType<Javadoc>().configureEach {
        options.encoding = Charsets.UTF_8.name()
    }
    tasks.withType<ProcessResources>().configureEach {
        filteringCharset = Charsets.UTF_8.name()
    }
    tasks.withType<Test>().configureEach {
        testLogging {
            showStackTraces = true
            exceptionFormat = TestExceptionFormat.FULL
            events(TestLogEvent.STANDARD_OUT)
        }
    }

    repositories {
        mavenCentral()
        maven(paperMavenPublicUrl)
    }
}

// paperweight's patch rebuild tasks stage their regenerated patches with `git add` in this repository. Gradle runs
// them in parallel, and concurrent `git add` calls fail on .git/index.lock, so they share a single-use lock.
abstract class RootGitIndexLock : BuildService<BuildServiceParameters.None>

val rootGitIndexLock = gradle.sharedServices.registerIfAbsent("rootGitIndexLock", RootGitIndexLock::class) {
    maxParallelUsages = 1
}

allprojects {
    tasks.withType<io.papermc.paperweight.core.tasks.patching.RebuildFilePatches>().configureEach {
        usesService(rootGitIndexLock)
    }
    tasks.withType<io.papermc.paperweight.tasks.RebuildGitPatches>().configureEach {
        usesService(rootGitIndexLock)
    }
}
