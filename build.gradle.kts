buildscript {
	repositories { mavenCentral() }
	dependencies {
		classpath("com.guardsquare:proguard-gradle:${property("proguard_version")}")
		classpath("org.ow2.asm:asm:9.7.1")
		classpath("org.ow2.asm:asm-commons:9.7.1")
		classpath("org.ow2.asm:asm-tree:9.7.1")
	}
}

plugins {
	id("net.fabricmc.fabric-loom-remap") version "1.15-SNAPSHOT"
}

version = property("mod_version")!!
group = property("maven_group")!!

base {
	archivesName.set(property("archives_base_name") as String)
}

loom {
	accessWidenerPath.set(file("src/main/resources/hackware.acw"))
	runConfigs.configureEach {
		vmArgs("-Xmx8G", "-Xms8G")
	}
}

repositories {
	exclusiveContent {
		forRepository {
			maven {
				name = "Modrinth"
				url = uri("https://api.modrinth.com/maven")
			}
		}
		filter { includeGroup("maven.modrinth") }
	}
}

dependencies {
	"mappings"(loom.officialMojangMappings())
	"minecraft"("com.mojang:minecraft:${property("minecraft_version")}")
	"modImplementation"("net.fabricmc:fabric-loader:${property("loader_version")}")
	"modImplementation"("net.fabricmc.fabric-api:fabric-api:${property("fabric_api_version")}")

	"modCompileOnly"("maven.modrinth:iris:${property("iris_version")}") { isTransitive = false }

	implementation("org.yaml:snakeyaml:${property("snakeyaml_version")}")
	"include"("org.yaml:snakeyaml:${property("snakeyaml_version")}")
}

tasks.processResources {
	val props = project.properties.filter { (_, v) -> v is String }
	inputs.properties(props)
	filesMatching("fabric.mod.json") {
		expand(props)
	}
}

java {
	sourceCompatibility = JavaVersion.VERSION_21
	targetCompatibility = JavaVersion.VERSION_21
}

// ── Prebuild code generation tasks (applied in order) ──
fileTree("${rootDir}/gradle/tasks/prebuild") { include("*.gradle.kts") }
	.sortedBy { it.name }
	.forEach { apply(from = it) }

tasks.named("compileJava") {
	dependsOn("generateBuildConstants", "generateShaderSources", "generateSoundRegistry", "generateViaMappings", "generateParticleRegistry")
}

tasks.named("processResources") {
	dependsOn("generateSoundRegistry", "generateParticleRegistry", "generatePacketMappings")
}

tasks.withType<AbstractArchiveTask>().configureEach {
	archiveVersion.set("")
}

// ── Obfuscation pipeline shared properties ──
// These ext properties are used by the task files in gradle/tasks/.

extra["remappedJarProvider"] = tasks.named("remapJar").flatMap { (it as AbstractArchiveTask).archiveFile }
extra["obfWorkDir"] = layout.buildDirectory.dir("obfuscation")
extra["proguardClasspath"] = buildscript.configurations.getByName("classpath")

val obfWorkDir = layout.buildDirectory.dir("obfuscation")
extra["flatJarOutput"] = obfWorkDir.map { dir -> dir.file("Hackware-flat.jar") }
extra["proguardJarOutput"] = obfWorkDir.map { dir -> dir.file("Hackware-proguard.jar") }
extra["encryptedJarOutput"] = obfWorkDir.map { dir -> dir.file("Hackware-strings.jar") }
extra["zkmJarOutput"] = obfWorkDir.map { dir -> dir.file("Hackware-zkm.jar") }

// Names of deps we want to shade (flatten + obfuscate). Others stay as JiJ.
extra["shadedDepPrefixes"] = listOf("snakeyaml")

// JDK jmod extraction helper (used by ProGuard + ZKM)
extra["javaModuleJars"] = {
	val javaHome = System.getenv("JAVA_HOME") ?: System.getProperty("java.home")
	val jmodsDir = file("$javaHome/jmods")
	if (!jmodsDir.exists()) {
		logger.warn("Skipping Java module libraries because $jmodsDir doesn't exist.")
		emptyList<File>()
	} else {
		jmodsDir.listFiles()?.filter { it.name.endsWith(".jmod") }?.toList() ?: emptyList()
	}
}

// Pre-register the obfuscate task so task files can reference it
tasks.register("obfuscate") {
	group = "obfuscation"
	description = "Runs the full obfuscation pipeline (flatten → ProGuard → encrypt strings → number encrypt → ZKM) and replaces Hackware.jar."
}

// Apply obfuscation task files in order
fileTree("${rootDir}/gradle/tasks") { include("*.gradle.kts", "*.gradle") }
	.sortedBy { it.name }
	.forEach { apply(from = it) }

// Make `build` produce the normal non-obfuscated jar
tasks.named("build") {
	dependsOn(tasks.named("assemble"))
}

// ── Dev build (skips obfuscation, debug-friendly) ──
tasks.register("dev") {
	group = "build"
	description = "Builds the mod without obfuscation (preserves symbols for debugging)."
	dependsOn(tasks.named("assemble"))
}

// ── dmt: dev build + link to Prism ──
tasks.register("dmt") {
	group = "build"
	description = "Dev build (no obfuscation) and link the jar into the PrismLauncher mods folder."
	dependsOn(tasks.named("dev"))
	finalizedBy(tasks.named("linkToPrism"))
}

loom {
	runConfigs.named("client") {
		val isDev = project.gradle.startParameter.taskNames.any { it == "dev" || it == "dmt" || it.contains("devBuild") }
		if (isDev) {
			vmArgs("-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5005")
		}
	}
}
