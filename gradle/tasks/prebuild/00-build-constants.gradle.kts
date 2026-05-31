import org.gradle.api.tasks.SourceSetContainer

val generatedDir = layout.buildDirectory.dir("generated/sources/buildconstants")

the<SourceSetContainer>()["main"].java.srcDir(generatedDir)

tasks.register("generateBuildConstants") {
	val outputDir = generatedDir
	val props = project.properties.filter { (k, v) ->
		v is String && !k.startsWith("org.") && !k.startsWith("system")
	}
	val isDevBuild = project.gradle.startParameter.taskNames.any { it == "dev" || it == "dmt" || it.contains("devBuild") }
	inputs.properties(props)
	inputs.property("devBuild", isDevBuild)
	outputs.dir(outputDir)

	doLast {
		val pkg = "me.hackware.client"
		val dir = outputDir.get().asFile.toPath().resolve(pkg.replace('.', '/'))
		dir.toFile().mkdirs()

		var gitHash = "unknown"
		var gitFullHash = "unknown"
		try {
			val proc = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
				.directory(projectDir).start()
			proc.waitFor()
			if (proc.exitValue() == 0) gitHash = proc.inputStream.bufferedReader().readText().trim()
		} catch (_: Exception) {}
		try {
			val proc = ProcessBuilder("git", "rev-parse", "HEAD")
				.directory(projectDir).start()
			proc.waitFor()
			if (proc.exitValue() == 0) gitFullHash = proc.inputStream.bufferedReader().readText().trim()
		} catch (_: Exception) {}

		val fields = props.map { (k, v) ->
			val name = k.replace(Regex("[^a-zA-Z0-9]"), "_").uppercase()
			"\tpublic static final String ${name} = \"${v.toString().replace("\"", "\\\"")}\";"
		}.joinToString("\n")

		dir.resolve("BuildConstants.java").toFile().writeText("""
package ${pkg};

public final class BuildConstants {
${fields}
	public static final String GIT_HASH = "${gitHash}";
	public static final String GIT_FULL_HASH = "${gitFullHash}";
	public static final boolean DEV_BUILD = ${isDevBuild};

	private BuildConstants() {}
}
""".trimStart())
	}
}
