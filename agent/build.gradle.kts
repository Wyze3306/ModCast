plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
}
dependencies { implementation("org.ow2.asm:asm:9.8") }
// Java 8 : le meme greffon doit entrer dans Minecraft 1.7.10 comme dans 26.x
tasks.withType<JavaCompile> { options.release.set(8); options.encoding = "UTF-8"; options.compilerArgs.add("-Xlint:-options") }
tasks.shadowJar {
    archiveFileName.set("passerelle-agent.jar")
    relocate("org.objectweb.asm", "passerelle.asm")
    manifest { attributes(
        "Premain-Class" to "passerelle.agent.Agent",
        "Agent-Class" to "passerelle.agent.Agent",
        "Can-Retransform-Classes" to "true") }
}
