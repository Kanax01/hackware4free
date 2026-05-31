import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider

// ── ZKM obfuscation (runs on string-encrypted jar) ──

@Suppress("UNCHECKED_CAST")
val encryptedJarOutput = extra["encryptedJarOutput"] as Provider<RegularFile>
@Suppress("UNCHECKED_CAST")
val zkmJarOutput = extra["zkmJarOutput"] as Provider<RegularFile>
@Suppress("UNCHECKED_CAST")
val shadedDepPrefixes = extra["shadedDepPrefixes"] as List<String>

val zkmCrackedJar = file("zkm/ZKM-cracked.jar")
val zkmJar = if (zkmCrackedJar.exists()) zkmCrackedJar else file("zkm/ZKM.jar")
val zkmScriptTemplate = file("zkm-script.zkm")
val zkmGeneratedScript = layout.buildDirectory.file("tmp/zkm-script-resolved.zkm")

tasks.register<JavaExec>("zkmObfuscate") {
	group = "obfuscation"
	description = "Runs Zelix KlassMaster on the string-encrypted jar."
	dependsOn(tasks.named("encryptStrings"))

	classpath = files(zkmJar)
	mainClass.set("ZKM")

	inputs.file(encryptedJarOutput)
	inputs.file(zkmScriptTemplate)
	outputs.file(zkmJarOutput)

	doFirst {
		if (!zkmJar.exists()) {
			throw GradleException("No ZKM runtime jar found. Expected $zkmCrackedJar (preferred) or zkm/ZKM.jar.")
		}

		val inputJarPath = encryptedJarOutput.get().asFile.absolutePath.replace('\\', '/')
		val outputJarPath = zkmJarOutput.get().asFile.absolutePath.replace('\\', '/')

		// Build classpath string for ZKM: JDK jmods-extracted + compile classpath
		val cpEntries = mutableListOf<String>()

		// JDK extracted modules
		val extractedModulesDir = layout.buildDirectory.dir("proguard/jmods-extracted").get().asFile
		if (extractedModulesDir.exists()) {
			extractedModulesDir.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
				cpEntries.add(dir.absolutePath.replace('\\', '/'))
			}
		}

		// Compile classpath (exclude shaded deps)
		configurations.getByName("compileClasspath").files.forEach { f ->
			if (f.exists()) {
				if (shadedDepPrefixes.any { prefix -> f.name.contains(prefix) }) return@forEach
				cpEntries.add(f.absolutePath.replace('\\', '/'))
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
						cpEntries.add(f.absolutePath.replace('\\', '/'))
						intermediaryFound = true
						println("[zkm] intermediary jar: ${f.absolutePath}")
					}
				}
			}
		}
		if (!intermediaryFound) {
			logger.warn("[zkm] WARNING: intermediary Minecraft jar not found – mixin references may cause issues")
		}

		val classpathStr = "\"${cpEntries.joinToString(File.pathSeparator)}\""

		// Resolve the ZKM script template
		var scriptContent = zkmScriptTemplate.readText()
		scriptContent = scriptContent.replace("CLASSPATH_PLACEHOLDER", classpathStr)
		scriptContent = scriptContent.replace("INPUT_JAR_PLACEHOLDER", "\"$inputJarPath\"")
		scriptContent = scriptContent.replace("OUTPUT_JAR_PLACEHOLDER", "\"$outputJarPath\"")

		// Resolve fixedClasses from ProGuard mapping (mixin classes renamed by ProGuard)
		val mappingFile = layout.buildDirectory.file("reports/proguard/mapping.txt").get().asFile
		val fixedClassesStmt: String
		if (mappingFile.exists()) {
			val mixinPrefixes = listOf("me.hackware.client.mixin.")
			val obfuscatedMixins = mutableListOf<String>()
			mappingFile.forEachLine { line ->
				if (!line.startsWith(' ') && line.contains(" -> ") && line.endsWith(':')) {
					val arrow = line.indexOf(" -> ")
					val oldName = line.substring(0, arrow)
					if (mixinPrefixes.any { prefix -> oldName.startsWith(prefix) }) {
						val newName = line.substring(arrow + 4, line.length - 1)
						obfuscatedMixins.add(newName)
					}
				}
			}
			if (obfuscatedMixins.isNotEmpty()) {
				fixedClassesStmt = "fixedClasses ${obfuscatedMixins.joinToString(" and\n              ")};"
				println("[zkm] fixedClasses: ${obfuscatedMixins.size} obfuscated mixin classes")
			} else {
				fixedClassesStmt = "// no mixin classes found in mapping"
			}
		} else {
			fixedClassesStmt = "fixedClasses me.hackware.client.mixin*.*;"
		}
		scriptContent = scriptContent.replace("FIXED_CLASSES_STATEMENT", fixedClassesStmt)

		val resolvedScript = zkmGeneratedScript.get().asFile
		resolvedScript.parentFile.mkdirs()
		resolvedScript.writeText(scriptContent)

		println("[zkm] input:  $inputJarPath")
		println("[zkm] output: $outputJarPath")
		println("[zkm] script: $resolvedScript")

		args = listOf(resolvedScript.absolutePath)
	}

	doLast {
		val expectedJar = zkmJarOutput.get().asFile
		if (!expectedJar.exists()) {
			val libsListing = expectedJar.parentFile?.listFiles()?.map { it.name }?.sorted() ?: emptyList()
			throw GradleException("ZKM output jar not found at $expectedJar. libs dir contents: $libsListing")
		}

		// Move ZKM logs from project root to build/reports/zkm/
		val reportsDir = layout.buildDirectory.dir("reports/zkm").get().asFile
		reportsDir.mkdirs()
		for (name in listOf("ChangeLog.txt", "ZKM_log.txt", "ZKM_TrimLog.txt")) {
			val f = file(name)
			if (f.exists()) {
				val dest = File(reportsDir, name)
				dest.writeText(f.readText())
				f.delete()
			}
		}
		println("[zkm] wrote ${expectedJar.name}")
	}
}
