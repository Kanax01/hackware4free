import org.gradle.api.tasks.SourceSetContainer

val shaderGenDir = layout.buildDirectory.dir("generated/sources/shaders")

the<SourceSetContainer>()["main"].java.srcDir(shaderGenDir)

tasks.register("generateShaderSources") {
	val shaderDir = file("src/main/shaders")
	val outputDir = shaderGenDir

	inputs.dir(shaderDir)
	outputs.dir(outputDir)

	doLast {
		val pkg = "me.hackware.client.render.postprocess"
		val pkgPath = outputDir.get().asFile.toPath().resolve(pkg.replace('.', '/'))
		pkgPath.toFile().mkdirs()

		mapOf("entity" to "EntityShaderSources", "hand" to "HandShaderSources").forEach { (subdir, className) ->
			val dir = File(shaderDir, subdir)
			if (!dir.exists()) return@forEach

			val sb = StringBuilder()
			sb.append("package ${pkg};\n\n")
			sb.append("public final class ${className} {\n\n")

			dir.listFiles()!!.sorted().forEach { file ->
				val baseName = file.name.replace(Regex("\\.[^.]+$"), "")
				val ext = file.name.substring(file.name.lastIndexOf('.') + 1)
				val fieldName = "${baseName}_${ext}".uppercase()
				var content = file.readText().replace("\r\n", "\n").replace("\r", "\n")

				// Escape backslashes for Java text blocks
				content = content.replace("\\", "\\\\")

				sb.append("    public static final String ${fieldName} =\n")
				sb.append("        \"\"\"\n")

				content.split("\n").forEach { line ->
					sb.append("        ${line}\n")
				}

				// Close text block
				sb.append("        \"\"\";\n\n")
			}

			sb.append("    private ${className}() {}\n")
			sb.append("}\n")

			pkgPath.resolve("${className}.java").toFile().writeText(sb.toString())
			println("Generated ${className}.java (${dir.listFiles()!!.size} shaders)")
		}
	}
}
