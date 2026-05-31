import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider

// ── Prism Launcher symlink ──
// After every successful build / obfuscate, link the produced jar into the
// PrismLauncher 1.21.11 mods folder so the freshly built jar is picked up
// without manual copying.

@Suppress("UNCHECKED_CAST")
val remappedJarProvider = extra["remappedJarProvider"] as Provider<RegularFile>

val prismModsDir = file("C:/Users/Shadow/AppData/Roaming/PrismLauncher/instances/1.21.11/minecraft/mods")

tasks.register("linkToPrism") {
	group = "build"
	description = "Symlinks the built jar into the PrismLauncher 1.21.11 mods folder."
	val sourceJarProvider = remappedJarProvider
	val modsDir = prismModsDir
	doLast {
		val sourceJar = sourceJarProvider.get().asFile
		if (!sourceJar.exists()) {
			logger.warn("[prism-link] source jar missing: $sourceJar")
			return@doLast
		}
		if (!modsDir.exists()) {
			logger.warn("[prism-link] Prism mods folder not found: $modsDir (skipping)")
			return@doLast
		}

		val target = File(modsDir, sourceJar.name).toPath()
		val src = sourceJar.toPath()

		try {
			java.nio.file.Files.deleteIfExists(target)
		} catch (e: Exception) {
			logger.warn("[prism-link] could not remove existing $target: ${e.message}")
			return@doLast
		}

		// 1) Symlink (preferred — auto-updates on every rebuild).
		try {
			java.nio.file.Files.createSymbolicLink(target, src)
			println("[prism-link] symlinked $target -> $src")
			return@doLast
		} catch (symlinkErr: Exception) {
			logger.lifecycle("[prism-link] symlink failed (${symlinkErr.javaClass.simpleName}: ${symlinkErr.message}); falling back to hard link")
		}

		// 2) Hard link (works on Windows without Developer Mode, same volume only).
		try {
			java.nio.file.Files.createLink(target, src)
			println("[prism-link] hard-linked $target -> $src")
			return@doLast
		} catch (hardlinkErr: Exception) {
			logger.lifecycle("[prism-link] hard link failed (${hardlinkErr.javaClass.simpleName}: ${hardlinkErr.message}); falling back to copy")
		}

		// 3) Plain copy.
		try {
			java.nio.file.Files.copy(src, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
			println("[prism-link] copied $src -> $target")
		} catch (copyErr: Exception) {
			logger.warn("[prism-link] copy failed: ${copyErr.message}")
		}
	}
}

tasks.named("build").configure {
	finalizedBy("linkToPrism")
}

tasks.named("obfuscate").configure {
	finalizedBy("linkToPrism")
}
