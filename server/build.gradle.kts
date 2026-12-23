plugins { application }
version = "0.1.0"
application { mainClass.set("modcast.Main"); applicationName = "modcast" }
tasks.jar { archiveFileName.set("modcast.jar") }
// The server looks for the agent next to its own jar
distributions { main { distributionBaseName.set("modcast"); contents { from(project(":agent").tasks.named("shadowJar")) { into("lib") } } } }
tasks.withType<JavaCompile> { options.encoding = "UTF-8" }
java { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }
dependencies {
    implementation("org.cloudburstmc.protocol:bedrock-codec:3.0.0.Beta15-20261129.211426-8")
    implementation("org.cloudburstmc.protocol:bedrock-connection:3.0.0.Beta15-20261129.211426-8")
    implementation("org.cloudburstmc.protocol:common:3.0.0.Beta15-20261129.211426-8")
    implementation("org.cloudburstmc.netty:netty-transport-nethernet:2.0.0.CR6-20261211.185005-30")
    implementation("dev.opencollab:libdatachannel-java-arch-detect:0.24.6.0-20261211.180842-17")
    implementation("org.jcraft:jorbis:0.0.17")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.18")
}
// Netty, Gson, BouncyCastle... come with the Bedrock libraries: we compile with exactly what is used at run time
configurations.compileClasspath { attributes { attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME)) } }
tasks.register<Copy>("libs") { from(configurations.runtimeClasspath); into(layout.buildDirectory.dir("libs-runtime")) }

// A folder that runs on any Windows PC, with its own Java inside: build/app/ModCast/ModCast.exe
val windowsApp = tasks.register<Exec>("windowsApp") {
    dependsOn("installDist")
    val out = layout.buildDirectory.dir("app").get().asFile
    val lib = layout.buildDirectory.dir("install/modcast/lib").get().asFile
    val icon = layout.projectDirectory.file("icon.ico").asFile
    val home = javaToolchains.launcherFor(java.toolchain).get().metadata.installationPath
    inputs.dir(lib); inputs.file(icon); outputs.dir(out)
    val texts = rootProject.layout.projectDirectory.dir("licenses").asFile
    val licence = rootProject.layout.projectDirectory.file("LICENSE").asFile
    inputs.dir(texts); inputs.file(licence)
    doFirst { out.deleteRecursively() }
    doLast {
        texts.copyRecursively(out.resolve("ModCast/licenses"))
        licence.copyTo(out.resolve("ModCast/LICENSE.txt"))
    }
    commandLine(home.file("bin/jpackage").asFile.path, "--type", "app-image", "--name", "ModCast", "--dest", out.path, "--input", lib.path,
        "--main-jar", "modcast.jar", "--main-class", "modcast.Main", "--icon", icon.path, "--java-options", "-Xmx768m",
        "--app-version", version.toString(), "--vendor", "Wyze3306", "--copyright", "Copyright (c) 2026 Wyze3306",
        "--description", "Play your modded Minecraft Java from Bedrock or a browser",
        "--add-modules", "java.desktop,java.logging,java.management,java.naming,java.net.http,java.sql,jdk.attach,jdk.crypto.ec,jdk.unsupported,jdk.zipfs",
        "--jlink-options", "--strip-debug --no-header-files --no-man-pages --compress=zip-6")
}
tasks.register<Zip>("windowsZip") { from(windowsApp); archiveFileName.set("ModCast-windows.zip"); destinationDirectory.set(layout.buildDirectory) }
