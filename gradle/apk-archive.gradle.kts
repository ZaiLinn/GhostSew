import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Copy
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

val registerApkArchive: (String, String, String, Provider<Directory>) -> Unit =
    { variantName, buildTypeName, versionName, apkDir ->
        val apkFileName = if (buildTypeName == "release") {
            "GhostSew-v$versionName.apk"
        } else {
            "GhostSew-v$versionName-$buildTypeName.apk"
        }
        val archiveTask = project.tasks.register<Copy>("archiveApk$variantName") {
            from(apkDir) {
                include("*.apk")
                rename { apkFileName }
            }
            into(rootProject.layout.projectDirectory.dir("dist"))
            doLast {
                // One retention limit across variants. Only prune our own top-level archives.
                val archiveName = Regex("""GhostSew-v\d+\.\d+\.\d+(?:-debug)?\.apk""")
                val files = checkNotNull(destinationDir.listFiles()) { "Cannot list $destinationDir" }
                files.filter {
                    archiveName.matches(it.name) && Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS)
                }.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name == apkFileName }.thenBy { it.name })
                    .dropLast(5)
                    .forEach { old ->
                        Files.delete(old.toPath())
                        logger.lifecycle("Removed old APK: ${old.name}")
                    }
            }
        }
        project.tasks.matching { it.name == "assemble$variantName" }.configureEach {
            finalizedBy(archiveTask)
        }
    }

extra["registerApkArchive"] = registerApkArchive
