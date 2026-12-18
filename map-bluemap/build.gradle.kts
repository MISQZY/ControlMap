val bluemapApiVersion = providers.gradleProperty("bluemap_api_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    maven("https://repo.bluecolored.de/releases") {
        content { includeGroup("de.bluecolored") }
    }
}

dependencies {
    api(project(":core"))
    compileOnly("de.bluecolored:bluemap-api:$bluemapApiVersion")

    testImplementation("de.bluecolored:bluemap-api:$bluemapApiVersion")
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
