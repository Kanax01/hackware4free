import java.io.ByteArrayInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider

@Suppress("UNCHECKED_CAST")
val remappedJarProvider = extra["remappedJarProvider"] as Provider<RegularFile>
@Suppress("UNCHECKED_CAST")
val flatJarOutput = extra["flatJarOutput"] as Provider<RegularFile>
@Suppress("UNCHECKED_CAST")
val shadedDepPrefixes = extra["shadedDepPrefixes"] as List<String>

tasks.register("flattenJar") {
	group = "obfuscation"
	description = "Extracts shaded JiJ dependencies into the main jar for obfuscation."
	dependsOn(tasks.named("remapJar"))
	inputs.file(remappedJarProvider)
	outputs.file(flatJarOutput)

	doLast {
		val remappedJar = remappedJarProvider.get().asFile
		val outJar = flatJarOutput.get().asFile
		outJar.parentFile.mkdirs()

		val tmpOut = File(outJar.parentFile, outJar.name + ".tmp")
		val zin = ZipFile(remappedJar)
		val zout = ZipOutputStream(FileOutputStream(tmpOut))
		val written = HashSet<String>()

		try {
			// Collect nested JiJ jars that should be shaded
			val shadedJarEntries = mutableListOf<java.util.zip.ZipEntry>()
			for (entry in zin.entries()) {
				if (entry.name.startsWith("META-INF/jars/")) {
					val jarName = entry.name.substring("META-INF/jars/".length)
					if (shadedDepPrefixes.any { prefix -> jarName.startsWith(prefix) }) {
						shadedJarEntries.add(entry)
					}
				}
			}

			// 1) Copy all entries from the main jar, excluding shaded nested jars
			for (entry in zin.entries()) {
				if (entry.isDirectory) continue
				if (entry.name.startsWith("META-INF/jars/")) {
					val jarName = entry.name.substring("META-INF/jars/".length)
					if (shadedDepPrefixes.any { prefix -> jarName.startsWith(prefix) }) continue
				}
				// Strip dev-only classes from production builds
				if (entry.name.startsWith("me/hackware/dev/")) continue
				// Strip dev-only resources
				if (entry.name == "assets/hackware/intermediary-to-named.map") continue
				// Rewrite fabric.mod.json to strip shaded JiJ references
				if (entry.name == "fabric.mod.json") {
					@Suppress("UNCHECKED_CAST")
					val json = groovy.json.JsonSlurper().parse(zin.getInputStream(entry)) as MutableMap<String, Any?>
					val jars = json["jars"]
					if (jars is MutableList<*>) {
						@Suppress("UNCHECKED_CAST")
						val jarsList = jars as MutableList<MutableMap<String, Any?>>
						jarsList.removeAll { jar ->
							val file = (jar["file"] as? String) ?: ""
							shadedDepPrefixes.any { prefix -> file.contains(prefix) }
						}
						if (jarsList.isEmpty()) json.remove("jars")
					}
					zout.putNextEntry(ZipEntry(entry.name))
					zout.write(groovy.json.JsonBuilder(json).toPrettyString().toByteArray())
					zout.closeEntry()
					written.add(entry.name)
					continue
				}
				if (written.add(entry.name)) {
					zout.putNextEntry(ZipEntry(entry.name))
					zin.getInputStream(entry).transferTo(zout)
					zout.closeEntry()
				}
			}

			// 2) Extract classes from shaded deps directly into the jar
			for (jijEntry in shadedJarEntries) {
				val innerBytes = zin.getInputStream(jijEntry).readAllBytes()
				val innerZip = ZipInputStream(ByteArrayInputStream(innerBytes))
				var innerEntry = innerZip.nextEntry
				while (innerEntry != null) {
					if (!innerEntry.isDirectory && !innerEntry.name.startsWith("META-INF/")) {
						if (written.add(innerEntry.name)) {
							zout.putNextEntry(ZipEntry(innerEntry.name))
							innerZip.transferTo(zout)
							zout.closeEntry()
						}
					}
					innerEntry = innerZip.nextEntry
				}
				innerZip.close()
			}
		} finally {
			zout.close()
			zin.close()
		}

		if (outJar.exists()) outJar.delete()
		tmpOut.renameTo(outJar)
		println("[flattenJar] wrote ${outJar.name} (${written.size} entries)")
	}
}
