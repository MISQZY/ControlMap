plugins {
    `maven-publish`
}

val jtsCoreVersion = providers.gradleProperty("jts_core_version").get()
val spigotVersion = providers.gradleProperty("spigot_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/") {
        content { includeGroup("org.spigotmc") }
    }
}

dependencies {
    implementation("org.locationtech.jts:jts-core:$jtsCoreVersion")
    compileOnly("org.spigotmc:spigot-api:$spigotVersion")

    testImplementation("org.spigotmc:spigot-api:$spigotVersion")
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            artifactId = "controlmap-core"
        }
    }
}
