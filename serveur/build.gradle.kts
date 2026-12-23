plugins { application }
application { mainClass.set("passerelle.Principal"); applicationName = "passerelle" }
// Le serveur cherche le greffon a cote de son propre jar
distributions { main { distributionBaseName.set("passerelle"); contents { from(project(":agent").tasks.named("shadowJar")) { into("lib") } } } }
tasks.withType<JavaCompile> { options.encoding = "UTF-8" }
java { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }
dependencies {
    implementation("org.cloudburstmc.protocol:bedrock-codec:3.0.0.Beta15-20261129.211426-8")
    implementation("org.cloudburstmc.protocol:bedrock-connection:3.0.0.Beta15-20261129.211426-8")
    implementation("org.cloudburstmc.protocol:common:3.0.0.Beta15-20261129.211426-8")
    implementation("org.cloudburstmc.netty:netty-transport-nethernet:2.0.0.CR6-20261211.185005-30")
    implementation("dev.opencollab:libdatachannel-java-arch-detect:0.24.6.0-20261211.180842-17")
    runtimeOnly("org.slf4j:slf4j-simple:2.0.18")
}
// Netty, Gson, BouncyCastle... arrivent avec les bibliotheques Bedrock : on compile avec exactement ce qui sert a l'execution
configurations.compileClasspath { attributes { attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME)) } }
tasks.register<Copy>("libs") { from(configurations.runtimeClasspath); into(layout.buildDirectory.dir("libs-runtime")) }
