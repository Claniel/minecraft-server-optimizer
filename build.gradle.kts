plugins {
    java
}

group = "io.github.claniel.optimizer"

val paperApi = providers.gradleProperty("paperApi").get()

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.lucko.me/")
}

dependencies {
    // Everything the plugin needs at runtime (Gson, SnakeYAML, Adventure) ships with the server.
    compileOnly("io.papermc.paper:paper-api:$paperApi")
    compileOnly("me.lucko:spark-api:0.1-SNAPSHOT")

    testImplementation("io.papermc.paper:paper-api:$paperApi")
    testImplementation("com.networknt:json-schema-validator:1.5.9")
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    // Minecraft 1.21.11 runs on Java 21, 26.x on Java 25. One jar for both.
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial,-classfile,-options", "-Werror"))
}

tasks.processResources {
    val props = mapOf("version" to project.version)
    inputs.properties(props)
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand(props)
    }
    // The guide data snapshot that works offline.
    from("data") {
        into("data")
        include("*.json", "schema/*.json")
    }
}

tasks.jar {
    archiveBaseName.set("ServerOptimizer")
    archiveVersion.set(project.version.toString())
    from("LICENSE") { into("META-INF") }
}

tasks.test {
    useJUnitPlatform()
    // The tests read the bundled data from the same folder the jar packs.
    systemProperty("optimizer.dataDir", file("data").absolutePath)
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
