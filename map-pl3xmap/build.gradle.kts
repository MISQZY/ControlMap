val pl3xmapVersion = providers.gradleProperty("pl3xmap_version").get()
val gsonVersion = providers.gradleProperty("gson_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    exclusiveContent {
        forRepository {
            maven("https://api.modrinth.com/maven")
        }
        filter {
            includeGroup("maven.modrinth")
        }
    }
}

dependencies {
    api(project(":core"))
    compileOnly("maven.modrinth:pl3xmap:$pl3xmapVersion")
    compileOnly("com.google.code.gson:gson:$gsonVersion")

    testImplementation("maven.modrinth:pl3xmap:$pl3xmapVersion")
    testImplementation("com.google.code.gson:gson:$gsonVersion")
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
