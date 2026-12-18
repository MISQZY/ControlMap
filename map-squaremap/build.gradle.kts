val spigotVersion = providers.gradleProperty("spigot_version").get()
val squaremapApiVersion = providers.gradleProperty("squaremap_api_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/") {
        content { includeGroup("org.spigotmc") }
    }
}

dependencies {
    api(project(":core"))
    compileOnly("org.spigotmc:spigot-api:$spigotVersion")
    compileOnly("xyz.jpenilla:squaremap-api:$squaremapApiVersion")

    testImplementation("org.spigotmc:spigot-api:$spigotVersion")
    testImplementation("xyz.jpenilla:squaremap-api:$squaremapApiVersion")
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
