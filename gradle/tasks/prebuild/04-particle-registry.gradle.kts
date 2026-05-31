import org.gradle.api.tasks.SourceSetContainer

val particleGenDir = layout.buildDirectory.dir("generated/sources/particles")
val particleResDir = layout.buildDirectory.dir("generated/resources/particles")

the<SourceSetContainer>()["main"].java.srcDir(particleGenDir)
the<SourceSetContainer>()["main"].resources.srcDir(particleResDir)

tasks.register("generateParticleRegistry") {
	val texturesDir = file("src/main/resources/assets/hackware/textures/particle")
	inputs.dir(texturesDir)
	outputs.dir(particleGenDir)
	outputs.dir(particleResDir)

	doLast {
		val particles = mutableListOf<String>()
		if (texturesDir.exists()) {
			texturesDir.walkTopDown().filter { it.name.endsWith(".png") }.forEach { f ->
				val rel = texturesDir.toPath().relativize(f.toPath()).toString()
					.replace('\\', '/').replaceFirst(Regex("\\.png$"), "")
				particles.add(rel)
			}
		}
		particles.sort()

		// ── Individual particle JSON files ──
		val particlesPath = particleResDir.get().asFile.toPath().resolve("assets/hackware/particles")
		particlesPath.toFile().mkdirs()

		particles.forEach { name ->
			val jsonFile = particlesPath.resolve("${name}.json").toFile()
			jsonFile.parentFile.mkdirs()
			jsonFile.writeText("""
{
  "textures": [
    "hackware:${name}"
  ]
}
""".trimStart())
		}

		// ── HackwareParticles.java ──
		val pkg = "me.hackware.client.render.particle"
		val javaPath = particleGenDir.get().asFile.toPath().resolve(pkg.replace('.', '/'))
		javaPath.toFile().mkdirs()

		fun toField(name: String): String =
			name.replace('/', '_').replace(Regex("[^a-zA-Z0-9_]"), "_").uppercase()

		val fields = particles.joinToString("\n") { name ->
			"    public static final SimpleParticleType ${toField(name)} = register(\"${name}\");"
		}

		javaPath.resolve("HackwareParticles.java").toFile().writeText("""
package ${pkg};

import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/**
 * Auto-generated from .png files in assets/hackware/textures/particle/.
 * Do not edit manually — add or remove .png files and rebuild.
 */
public final class HackwareParticles {

    private static final java.util.Map<String, SimpleParticleType> REGISTRY = new java.util.HashMap<>();

${fields}

    public static SimpleParticleType get(String name) {
        return REGISTRY.get(name.toLowerCase(java.util.Locale.ROOT));
    }

    private static SimpleParticleType register(String name) {
        Identifier id = Identifier.fromNamespaceAndPath("hackware", name);
        SimpleParticleType type = Registry.register(BuiltInRegistries.PARTICLE_TYPE, id, FabricParticleTypes.simple());
        REGISTRY.put(name.toLowerCase(java.util.Locale.ROOT), type);
        return type;
    }

    /** No-op call to force class-init / registry registration. */
    public static void init() {}

    private HackwareParticles() {}
}
""".trimStart())
		println("Generated HackwareParticles.java + particle JSONs (${particles.size} particles)")
	}
}
