import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider

@Suppress("UNCHECKED_CAST")
val flatJarOutput = extra["flatJarOutput"] as Provider<RegularFile>
@Suppress("UNCHECKED_CAST")
val proguardJarOutput = extra["proguardJarOutput"] as Provider<RegularFile>
@Suppress("UNCHECKED_CAST")
val javaModuleJars = extra["javaModuleJars"] as () -> List<File>
@Suppress("UNCHECKED_CAST")
val shadedDepPrefixes = extra["shadedDepPrefixes"] as List<String>
val proguardClasspath = extra["proguardClasspath"] as org.gradle.api.file.FileCollection

tasks.register<JavaExec>("obfuscatedJar") {
	group = "obfuscation"
	description = "Runs ProGuard to produce an obfuscated jar."
	dependsOn(tasks.named("flattenJar"))
	inputs.file(flatJarOutput)
	outputs.file(proguardJarOutput)

	classpath = proguardClasspath
	mainClass.set("proguard.ProGuard")

	doFirst {
		// Build a ProGuard config file dynamically
		val configLines = mutableListOf<String>()

		// Include the static rules file
		configLines.add("-include \"${file("proguard-rules.pro").absolutePath.replace('\\', '/')}\"")

		// Input/output
		configLines.add("-injars \"${flatJarOutput.get().asFile.absolutePath.replace('\\', '/')}\"")
		configLines.add("-outjars \"${proguardJarOutput.get().asFile.absolutePath.replace('\\', '/')}\"")

		// Mapping file
		val mappingFile = layout.buildDirectory.file("reports/proguard/mapping.txt").get().asFile
		mappingFile.parentFile.mkdirs()
		configLines.add("-printmapping \"${mappingFile.absolutePath.replace('\\', '/')}\"")

		// JDK modules
		val moduleJars = javaModuleJars()
		val stagedJmodsDir = layout.buildDirectory.dir("proguard/jmods").get().asFile
		val extractedModulesDir = layout.buildDirectory.dir("proguard/jmods-extracted").get().asFile
		stagedJmodsDir.mkdirs()
		extractedModulesDir.mkdirs()

		for (modulePath in moduleJars) {
			val stagedFile = File(stagedJmodsDir, modulePath.name)
			if (!stagedFile.exists() || stagedFile.lastModified() < modulePath.lastModified()) {
				java.nio.file.Files.copy(
					modulePath.toPath(),
					stagedFile.toPath(),
					java.nio.file.StandardCopyOption.REPLACE_EXISTING
				)
			}

			val moduleName = modulePath.name.replace(".jmod", "")
			val extractedDir = File(extractedModulesDir, moduleName)
			if (!extractedDir.exists() || extractedDir.lastModified() < stagedFile.lastModified()) {
				project.delete(extractedDir)
				project.copy {
					from(project.zipTree(stagedFile))
					includeEmptyDirs = false
					include("classes/**")
					eachFile { path = path.removePrefix("classes/") }
					into(extractedDir)
				}
				extractedDir.setLastModified(stagedFile.lastModified())
			}

			configLines.add("-libraryjars \"${extractedDir.absolutePath.replace('\\', '/')}\"")
		}

		// Compile classpath (includes Minecraft, Fabric, mods, libraries)
		val compileDeps = configurations.getByName("compileClasspath").files
		for (dependencyJar in compileDeps) {
			if (dependencyJar.exists()) {
				if (shadedDepPrefixes.any { prefix -> dependencyJar.name.contains(prefix) }) continue
				configLines.add("-libraryjars \"${dependencyJar.absolutePath.replace('\\', '/')}\"")
			}
		}

		// Intermediary-mapped Minecraft jar
		var intermediaryFound = false
		val loomCacheRoots = listOf(
			File(gradle.gradleUserHomeDir, "caches/fabric-loom"),
			File(projectDir, ".gradle/loom-cache"),
		)
		for (root in loomCacheRoots) {
			if (root.exists()) {
				root.walkTopDown().forEach { f ->
					if (f.name.endsWith(".jar") && !f.name.contains("sources")
						&& f.absolutePath.contains("minecraft-merged-intermediary")
						&& f.absolutePath.contains(project.property("minecraft_version") as String)) {
						configLines.add("-libraryjars \"${f.absolutePath.replace('\\', '/')}\"")
						intermediaryFound = true
					}
				}
			}
		}
		if (!intermediaryFound) {
			logger.warn("[proguard] WARNING: intermediary Minecraft jar not found – class hierarchy may be incomplete")
		}

		// Write the generated config
		val generatedConfig = layout.buildDirectory.file("tmp/proguard-generated.pro").get().asFile
		generatedConfig.parentFile.mkdirs()
		generatedConfig.writeText(configLines.joinToString("\n"))

		args = listOf("@${generatedConfig.absolutePath}")
	}

	doLast {
		val proguardJar = proguardJarOutput.get().asFile
		val mappingFile = layout.buildDirectory.file("reports/proguard/mapping.txt").get().asFile
		if (!mappingFile.exists()) {
			println("[proguard] wrote ${proguardJar.name} (no mapping, skipping JSON rewrite)")
			return@doLast
		}

		// Parse class-level mappings: "old.Name -> new.Name:"
		val classMap = mutableMapOf<String, String>()
		mappingFile.forEachLine { line ->
			if (!line.startsWith(' ') && line.contains(" -> ") && line.endsWith(':')) {
				val arrow = line.indexOf(" -> ")
				val oldName = line.substring(0, arrow)
				val newName = line.substring(arrow + 4, line.length - 1)
				classMap[oldName] = newName
			}
		}

		// Build resource rename map (hash-rename all root resources except fabric.mod.json)
		val hashContents = { contents: ByteArray, name: String ->
			var ext = if (name.contains('.')) name.substring(name.indexOf('.')) else ""
			if (ext == ".mixins.json") ext = ".json"
			val digest = MessageDigest.getInstance("SHA-256")
			val hash = digest.digest(contents).joinToString("") { "%02x".format(it) }.substring(0, 8)
			hash + ext
		}
		val resourceRenames = mutableMapOf<String, String>()
		val mixinPaths = mutableSetOf<String>()
		val zinScan = ZipFile(proguardJar)
		try {
			for (entry in zinScan.entries()) {
				if (!entry.isDirectory && !entry.name.contains('/') && entry.name != "fabric.mod.json") {
					val contents = zinScan.getInputStream(entry).readAllBytes()
					resourceRenames[entry.name] = hashContents(contents, entry.name)
				}
			}
			// Parse fabric.mod.json to find referenced resources
			val fmjEntry = zinScan.getEntry("fabric.mod.json")
			if (fmjEntry != null) {
				@Suppress("UNCHECKED_CAST")
				val fmj = groovy.json.JsonSlurper().parse(zinScan.getInputStream(fmjEntry)) as Map<String, Any?>
				val mixins = fmj["mixins"]
				if (mixins is List<*>) {
					mixins.forEach { mixinPaths.add(it.toString()) }
				}
				val referencedPaths = mutableSetOf<String>()
				referencedPaths.addAll(mixinPaths)
				fmj["accessWidener"]?.let { referencedPaths.add(it.toString()) }
				fmj["icon"]?.let { referencedPaths.add(it.toString()) }
				for (path in referencedPaths) {
					if (!resourceRenames.containsKey(path) && path.contains('/')) {
						val refEntry = zinScan.getEntry(path)
						if (refEntry != null) {
							val contents = zinScan.getInputStream(refEntry).readAllBytes()
							resourceRenames[path] = hashContents(contents, path)
						}
					}
				}
			}
		} finally {
			zinScan.close()
		}
		println("[proguard] classMap: ${classMap.size} entries, renames: ${resourceRenames.size}")

		// Rewrite JSON files inside the ProGuard output jar with obfuscated class names
		val tmpOut = File(proguardJar.parentFile, proguardJar.name + ".tmp")
		val zin = ZipFile(proguardJar)
		val zout = ZipOutputStream(FileOutputStream(tmpOut))

		try {
			for (entry in zin.entries()) {
				if (entry.isDirectory) continue
				val outName = resourceRenames.getOrDefault(entry.name, entry.name)
				zout.putNextEntry(ZipEntry(outName))

				if (entry.name == "fabric.mod.json") {
					@Suppress("UNCHECKED_CAST")
					val json = groovy.json.JsonSlurper().parse(zin.getInputStream(entry)) as MutableMap<String, Any?>
					val entrypoints = json["entrypoints"]
					if (entrypoints is MutableMap<*, *>) {
						@Suppress("UNCHECKED_CAST")
						val eps = entrypoints as MutableMap<String, MutableList<Any>>
						for ((key, classes) in eps) {
							eps[key] = classes.map { fqcn ->
								classMap.getOrDefault(fqcn.toString(), fqcn.toString())
							}.toMutableList()
						}
					}
					// Rename mixin config references
					val mixins = json["mixins"]
					if (mixins is List<*>) {
						json["mixins"] = mixins.map { name ->
							resourceRenames.getOrDefault(name.toString(), name.toString())
						}
					}
					// Rename access widener reference
					json["accessWidener"]?.let { aw ->
						json["accessWidener"] = resourceRenames.getOrDefault(aw.toString(), aw.toString())
					}
					// Rename icon reference
					json["icon"]?.let { icon ->
						json["icon"] = resourceRenames.getOrDefault(icon.toString(), icon.toString())
					}
					zout.write(groovy.json.JsonBuilder(json).toString().toByteArray())
				} else if (mixinPaths.contains(entry.name)) {
					@Suppress("UNCHECKED_CAST")
					val json = groovy.json.JsonSlurper().parse(zin.getInputStream(entry)) as MutableMap<String, Any?>
					val oldPkg = (json["package"] as? String) ?: ""
					val newPkg = "me.hackware.client.mixin"

					for (side in listOf("client", "server", "common")) {
						val sideList = json[side]
						if (sideList is List<*>) {
							json[side] = sideList.map { simpleName ->
								val fqcn = if (oldPkg.isNotEmpty()) "$oldPkg.$simpleName" else simpleName.toString()
								var mapped = classMap.getOrDefault(fqcn, fqcn)
								// Strip the mixin package prefix to get the simple name
								if (mapped.startsWith("$newPkg.")) {
									mapped = mapped.substring(newPkg.length + 1)
								}
								mapped
							}
						}
					}
					json["package"] = newPkg
					zout.write(groovy.json.JsonBuilder(json).toString().toByteArray())
				} else if (entry.name.endsWith(".json")) {
					val json = groovy.json.JsonSlurper().parse(zin.getInputStream(entry))
					zout.write(groovy.json.JsonBuilder(json).toString().toByteArray())
				} else {
					zin.getInputStream(entry).transferTo(zout)
				}

				zout.closeEntry()
			}
		} finally {
			zout.close()
			zin.close()
		}

		proguardJar.delete()
		tmpOut.renameTo(proguardJar)
		println("[proguard] wrote ${proguardJar.name} (JSON files updated with obfuscated names)")
	}
}
