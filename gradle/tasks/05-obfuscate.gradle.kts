import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider

// ── Obfuscation orchestrator ──

@Suppress("UNCHECKED_CAST")
val remappedJarProvider = extra["remappedJarProvider"] as Provider<RegularFile>
@Suppress("UNCHECKED_CAST")
val zkmJarOutput = extra["zkmJarOutput"] as Provider<RegularFile>

// When 'obfuscate' is in the task graph, force remapJar to re-run so we always
// start from a clean (non-obfuscated) jar.
gradle.taskGraph.whenReady {
	if (hasTask(":obfuscate")) {
		tasks.named("remapJar").configure { outputs.upToDateWhen { false } }
		tasks.named("flattenJar").configure { outputs.upToDateWhen { false } }
	}
}

// Wire obfuscate: remapJar → flatten → ProGuard → encrypt strings → ZKM → replace Hackware.jar
tasks.named("obfuscate") {
	dependsOn(tasks.named("remapJar"), tasks.named("zkmObfuscate"))
	doLast {
		val finalJar = zkmJarOutput.get().asFile
		val hackwareJar = remappedJarProvider.get().asFile
		if (!finalJar.exists()) {
			throw GradleException("Obfuscation output not found at $finalJar")
		}
		java.nio.file.Files.copy(
			finalJar.toPath(),
			hackwareJar.toPath(),
			java.nio.file.StandardCopyOption.REPLACE_EXISTING
		)
		println("[obfuscate] replaced ${hackwareJar.name} with obfuscated jar")
	}
}
