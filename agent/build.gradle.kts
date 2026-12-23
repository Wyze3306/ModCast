plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
}
dependencies { implementation("org.ow2.asm:asm:9.8") }
// Java 8: the same agent has to fit into Minecraft 1.7.10 as well as 26.x
tasks.withType<JavaCompile> { options.release.set(8); options.encoding = "UTF-8"; options.compilerArgs.add("-Xlint:-options") }
tasks.shadowJar {
    archiveFileName.set("modcast-agent.jar")
    relocate("org.objectweb.asm", "modcast.asm")
    manifest { attributes(
        "Premain-Class" to "modcast.agent.Agent",
        "Agent-Class" to "modcast.agent.Agent",
        "Can-Retransform-Classes" to "true") }
}
