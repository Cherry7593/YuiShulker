plugins {
    kotlin("jvm") version "2.4.21"
    id("com.gradleup.shadow") version "9.6.1"
}

group = "org.tsl.yuishulker"
version = "0.3.2"
base.archivesName = "YuiShulker"

kotlin {
    jvmToolchain(25)
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

val paperApi = "io.papermc.paper:paper-api:26.2.build.127-stable"

dependencies {
    compileOnly(paperApi)
    implementation(kotlin("stdlib"))
    implementation("org.bstats:bstats-bukkit:3.2.1")

    testImplementation(paperApi)
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

tasks.processResources {
    val pluginVersion = project.version.toString()
    inputs.property("version", pluginVersion)
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") {
        expand("version" to pluginVersion)
    }
}

tasks.shadowJar {
    archiveClassifier.set("")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    // 仅保留实际用到的 Kotlin 运行库类，保持成品精简
    minimize()
    relocate("kotlin", "${project.group}.libs.kotlin")
    relocate("org.bstats", "${project.group}.libs.bstats")
    relocate("org.intellij.lang.annotations", "${project.group}.libs.annotations.intellij")
    relocate("org.jetbrains.annotations", "${project.group}.libs.annotations.jetbrains")
    exclude("META-INF/*.kotlin_module", "META-INF/versions/**/module-info.class", "DebugProbesKt.bin")
}

tasks.jar {
    archiveClassifier.set("plain")
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}
