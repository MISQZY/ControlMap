val dynmapApiVersion = providers.gradleProperty("dynmap_api_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    maven("https://nexus.scarsz.me/content/groups/public/") {
        content { includeGroup("us.dynmap") }
    }
    maven("https://repo.mikeprimm.com/") {
        content { includeGroup("us.dynmap") }
    }
}

dependencies {
    api(project(":core"))
    compileOnly("us.dynmap:DynmapCoreAPI:$dynmapApiVersion") { isTransitive = false }

    testImplementation("us.dynmap:DynmapCoreAPI:$dynmapApiVersion") { isTransitive = false }
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
