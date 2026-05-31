import org.gradle.api.tasks.SourceSetContainer

val soundGenDir = layout.buildDirectory.dir("generated/sources/sounds")
val soundResDir = layout.buildDirectory.dir("generated/resources/sounds")

the<SourceSetContainer>()["main"].java.srcDir(soundGenDir)
the<SourceSetContainer>()["main"].resources.srcDir(soundResDir)

tasks.register("generateSoundRegistry") {
	val soundsDir = file("src/main/resources/assets/hackware/sounds")
	inputs.dir(soundsDir)
	outputs.dir(soundGenDir)
	outputs.dir(soundResDir)

	doLast {
		val sounds = mutableListOf<String>()
		if (soundsDir.exists()) {
			soundsDir.walkTopDown().filter { it.name.endsWith(".ogg") }.forEach { f ->
				val rel = soundsDir.toPath().relativize(f.toPath()).toString()
					.replace('\\', '/').replaceFirst(Regex("\\.ogg$"), "")
				sounds.add(rel)
			}
		}
		sounds.sort()

		// ── sounds.json ──
		val jsonPath = soundResDir.get().asFile.toPath().resolve("assets/hackware")
		jsonPath.toFile().mkdirs()

		val jsonEntries = sounds.joinToString(",\n") { name ->
			"""    "${name}": {
        "sounds": [
            {
                "name": "hackware:${name}",
                "stream": false
            }
        ]
    }"""
		}

		jsonPath.resolve("sounds.json").toFile().writeText("{\n${jsonEntries}\n}\n")

		// ── HackwareSounds.java ──
		val pkg = "me.hackware.api.util"
		val javaPath = soundGenDir.get().asFile.toPath().resolve(pkg.replace('.', '/'))
		javaPath.toFile().mkdirs()

		fun toField(name: String): String =
			name.replace('/', '_').replace(Regex("[^a-zA-Z0-9_]"), "_").uppercase()

		val fields = sounds.joinToString("\n") { name ->
			"    public static final SoundEvent ${toField(name)} = createSound(\"${name}\");"
		}

		val registrations = sounds.joinToString("\n") { name ->
			"        Registry.register(BuiltInRegistries.SOUND_EVENT, ${toField(name)}.location(), ${toField(name)});"
		}

		javaPath.resolve("HackwareSounds.java").toFile().writeText("""
package ${pkg};

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/**
 * Auto-generated from .ogg files in assets/hackware/sounds/.
 * Do not edit manually — add or remove .ogg files and rebuild.
 */
public final class HackwareSounds {

${fields}

    private static SoundEvent createSound(String name) {
        return SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("hackware", name));
    }

    public static void registerAll() {
${registrations}
    }

    private HackwareSounds() {}
}
""".trimStart())
		println("Generated HackwareSounds.java + sounds.json (${sounds.size} sounds)")
	}
}
