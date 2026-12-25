import java.time.Duration

plugins {
    java
    id("io.papermc.paperweight.userdev") version "2.0.0-beta.24"
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

group = "dev.minecp"
version = "1.4.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    paperweight.paperDevBundle("26.4.1.build.90-beta") // matches the server build; includes the API. Beta: move to 26.4.1.build.<n>-stable once Paper publishes one
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.processResources {
    val v = project.version.toString()
    inputs.property("version", v)
    filesMatching("paper-plugin.yml") { expand("version" to v) } // its version is the build's
}

tasks.jar {
    archiveBaseName = "Colonies" // the plugin's public name; the code and its namespace stay "minecp"
}

tasks.compileJava {
    options.release = 25
    options.compilerArgs.add("-Xlint:deprecation") // list every deprecated call, so each Paper update shows what to move off
}

tasks.test {
    useJUnitPlatform()
    workingDir = layout.buildDirectory.dir("test-run").get().asFile.also { it.mkdirs() } // vanilla classes write logs/ here
}

tasks.runServer {
    minecraftVersion("26.4.1")
}

// The structure data packs (tools/convert_blueprints.py), from the mod's blueprints in the local MineColonies checkout
// (minecolonies/, git-ignored). `./gradlew datapacks` builds build/datapacks/minecp-<style>-<version>.zip, each pack's
// description naming the plugin version, and refreshes docs/structures/<style>.json; `./gradlew installDatapacks` also
// puts them in run/world/datapacks for the dev server (restart it or /reload to load them). Neither touches the jar.
val packStyles = listOf("medievaloak", "medievalspruce", "medievalbirch", "medievaldarkoak", "cavern")
// Each pack and the blueprint folder it is made from. The original style is also the one every style borrows the huts
// it lacks from (the mod falls back to another pack too), the quarries and the stable among them.
val packSources = (packStyles + "original").associateWith { it }
val blueprints = layout.projectDirectory.dir("minecolonies/src/main/resources/blueprints/minecolonies")

val convertTasks = packSources.keys.associateWith { pack ->
    tasks.register<Exec>("convertDatapack_$pack") {
        group = "minecp"
        description = "Converts the $pack blueprints into a data pack folder."
        val source = blueprints.dir(packSources.getValue(pack))
        val out = layout.buildDirectory.dir("datapacks/minecp-$pack")
        val report = layout.projectDirectory.file("docs/structures/$pack.json")
        val v = project.version.toString()
        inputs.dir(source)
        inputs.file("tools/convert_blueprints.py")
        inputs.file("tools/nbt.py")
        inputs.file("tools/blocks-26.4.json")
        inputs.property("version", v)
        outputs.dir(out)
        outputs.file(report)
        doFirst {
            if (!source.asFile.isDirectory) throw GradleException("No blueprints at ${source.asFile}: clone MineColonies into minecolonies/")
            out.get().asFile.deleteRecursively()
        }
        // the original pack, which every server has, also carries the Nether's supply ship, which only the warped style has
        val netherShip = blueprints.file("warped/decorations/supplies/nethership.blueprint")
        val extra = if (pack == "original") listOf("--also", netherShip.asFile.path) else listOf()
        if (pack == "original") inputs.file(netherShip)
        commandLine(listOf("python3", "tools/convert_blueprints.py", source.asFile.path, out.get().asFile.path, report.asFile.path, "--version", v,
                "--pack-name", packSources.getValue(pack)) + extra) // structures named minecp:<style>/<path>, as in the mod
    }
}

val zipTasks = packSources.keys.map { pack ->
    tasks.register<Zip>("zipDatapack_$pack") {
        group = "minecp"
        description = "Zips the $pack data pack, named with the plugin version."
        from(convertTasks.getValue(pack)) // its output folder: pack.mcmeta at the zip's root
        archiveFileName = "minecp-$pack-${project.version}.zip"
        destinationDirectory = layout.buildDirectory.dir("datapacks")
    }
}

tasks.register("datapacks") {
    group = "minecp"
    description = "Builds every style's structure data pack as build/datapacks/minecp-<style>-<version>.zip."
    dependsOn(zipTasks)
}

val installTasks = packSources.keys.map { pack ->
    tasks.register<Sync>("installDatapack_$pack") {
        group = "minecp"
        description = "Puts the $pack data pack in run/world/datapacks."
        from(convertTasks.getValue(pack))
        into(layout.projectDirectory.dir("run/world/datapacks/minecp-$pack")) // only this pack's folder is replaced
    }
}

tasks.register("installDatapacks") {
    group = "minecp"
    description = "Builds the data packs and puts them in run/world/datapacks for the dev server."
    dependsOn(installTasks)
}

// Server tests (src/serverTest): `./gradlew serverTest` starts a throwaway Paper server in build/server-test with a
// fresh flat world, loads the plugin with the tests in it (dev.minecp.ServerTests, a MineCP subclass, so tests can use
// package-private code), runs every scenario and stops. Results go to build/server-test/server-tests.txt; the task
// fails if any failed. The real jar (build/libs) isn't touched. Needs the MineColonies checkout for the data packs.
val serverTest: SourceSet = sourceSets.create("serverTest") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
}
tasks.named<JavaCompile>("compileServerTestJava") { options.release = 25 }

val serverTestJar = tasks.register<Jar>("serverTestJar") {
    group = "minecp"
    description = "The plugin with its server tests in it, for serverTest only."
    archiveFileName = "Colonies-servertest.jar"
    destinationDirectory = layout.buildDirectory.dir("server-test-jar") // never build/libs, which runServer loads
    from(sourceSets.main.get().output) {
        filesMatching("paper-plugin.yml") { filter { it.replace("main: dev.minecp.MineCP", "main: dev.minecp.ServerTests") } }
    }
    from(serverTest.output)
}

val serverTestDir = layout.buildDirectory.dir("server-test")
val packDir = layout.buildDirectory.dir("datapacks")
tasks.register<xyz.jpenilla.runpaper.task.RunServer>("serverTest") {
    group = "minecp"
    description = "Runs the server tests on a throwaway Paper server (build/server-test)."
    minecraftVersion("26.4.1")
    runDirectory(serverTestDir.get().asFile)
    pluginJars(serverTestJar.flatMap { it.archiveFile })
    timeout = Duration.ofMinutes(30) // if the tests never start (MineCP failed to enable, or paper-plugin.yml's main: changed), the server never stops
    systemProperty("com.mojang.eula.agree", "true")
    systemProperty("minecp.servertest.only", providers.gradleProperty("only").getOrElse("")) // -Ponly=nms runs the tests whose names contain it
    // -Pregolden: the golden save scenario writes its file instead of checking against it
    systemProperty("minecp.servertest.regolden",
        if (providers.gradleProperty("regolden").isPresent) layout.projectDirectory.file("src/serverTest/resources/golden-colony.yml").asFile.absolutePath else "")
    val packs = listOf("original", "medievaloak" /* Colony.DEFAULT_STYLE */)
    packs.forEach { dependsOn(convertTasks.getValue(it)) }
    doFirst {
        val dir = serverTestDir.get().asFile
        listOf("world", "world_nether", "world_the_end", "plugins/Colonies", "server-tests.txt").forEach { dir.resolve(it).deleteRecursively() }
        dir.mkdirs()
        dir.resolve("eula.txt").writeText("eula=true\n")
        dir.resolve("server.properties").writeText(listOf(
            "level-type=minecraft:flat", "generator-settings={\"layers\":[{\"block\":\"minecraft:bedrock\",\"height\":1},{\"block\":\"minecraft:dirt\",\"height\":2},{\"block\":\"minecraft:grass_block\",\"height\":1}],\"biome\":\"minecraft:plains\"}",
            "generate-structures=false", "online-mode=false", "spawn-protection=0",
            "pause-when-empty-seconds=-1", // the server would stop ticking with nobody online
            "server-port=25599", "view-distance=4", "simulation-distance=4", "spawn-monsters=false", "max-tick-time=-1").joinToString("\n") + "\n")
        packs.forEach { pack -> packDir.get().asFile.resolve("minecp-$pack").copyRecursively(dir.resolve("world/datapacks/minecp-$pack")) }
    }
    doLast {
        val report = serverTestDir.get().asFile.resolve("server-tests.txt")
        if (!report.isFile) throw GradleException("The server stopped before the tests finished: see build/server-test/logs/latest.log")
        val text = report.readText()
        if (text.isBlank()) throw GradleException("No server test ran: none matched -Ponly (it is case-sensitive)")
        println(text)
        if (text.lines().any { it.startsWith("FAIL") }) throw GradleException("Server tests failed: see build/server-test/server-tests.txt")
    }
}
