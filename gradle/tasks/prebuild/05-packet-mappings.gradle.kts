import org.gradle.api.tasks.SourceSetContainer

val packetMappingsOutput = layout.buildDirectory.dir("generated/resources/packet-mappings")

the<SourceSetContainer>()["main"].resources.srcDir(packetMappingsOutput)

tasks.register("generatePacketMappings") {
    group = "generation"
    description = "Extracts intermediary→named mappings for packet classes/fields from the Loom tiny file."

    val mcVersion = project.property("minecraft_version") as String
    val tinyFile = file("${System.getProperty("user.home")}/.gradle/caches/fabric-loom/$mcVersion/loom.mappings.1_21_11.layered+hash.2198-v2/mappings.tiny")

    inputs.file(tinyFile)
    outputs.dir(packetMappingsOutput)

    doLast {
        if (!tinyFile.exists()) {
            throw GradleException("Tiny mappings not found at $tinyFile — run a build first to populate Loom cache.")
        }

        val classMap = mutableMapOf<String, String>()  // intermediary/full → named/simple
        val fieldMap = mutableMapOf<String, String>()   // intermediary_class.intermediary_field → named_field

        var currentIntermediaryClass: String? = null

        tinyFile.forEachLine { line ->
            when {
                line.startsWith("c\t") -> {
                    // c  official  intermediary  named
                    val parts = line.split('\t')
                    if (parts.size >= 4) {
                        val intermediary = parts[2]  // e.g. net/minecraft/class_2743
                        val named = parts[3]         // e.g. net/minecraft/network/protocol/game/ClientboundSetEntityMotionPacket
                        currentIntermediaryClass = intermediary

                        // Extract simple name from named
                        val simple = named.substringAfterLast('/').substringAfterLast('$')
                        classMap[intermediary] = simple
                    }
                }
                line.startsWith("\tf\t") && currentIntermediaryClass != null -> {
                    // \tf  descriptor  official  intermediary  named
                    val parts = line.substring(1).split('\t')  // skip leading tab
                    if (parts.size >= 5) {
                        val intermediaryField = parts[3]  // e.g. field_12564
                        val namedField = parts[4]         // e.g. id
                        fieldMap["$currentIntermediaryClass.$intermediaryField"] = namedField
                    }
                }
                line.startsWith("\tm\t") || line.startsWith("\t\t") -> {
                    // method or comment — ignore
                }
                else -> {
                    // Non-indented line that isn't a class resets context
                    if (!line.startsWith("\t")) currentIntermediaryClass = null
                }
            }
        }

        // Write output
        val outDir = packetMappingsOutput.get().asFile.resolve("assets/hackware")
        outDir.mkdirs()
        val outFile = File(outDir, "intermediary-to-named.map")

        outFile.bufferedWriter().use { w ->
            w.write("# Auto-generated intermediary→named mappings (classes + fields)")
            w.newLine()
            w.write("# Format: C <intermediary>=<namedSimple>  |  F <intermediaryClass>.<intermediaryField>=<namedField>")
            w.newLine()
            classMap.toSortedMap().forEach { (k, v) ->
                w.write("C $k=$v")
                w.newLine()
            }
            fieldMap.toSortedMap().forEach { (k, v) ->
                w.write("F $k=$v")
                w.newLine()
            }
        }

        println("[packet-mappings] wrote ${classMap.size} classes, ${fieldMap.size} fields to ${outFile.name}")
    }
}
