val projectName = providers.gradleProperty("project_name").get()
val relocatedPattern = providers.gradleProperty("relocated_pattern").get()
val paperApiVersion = providers.gradleProperty("paper_api_version").get()
val flectonePulseApiVersion = providers.gradleProperty("flectonepulse_api_version").get()
val adventureApiVersion = providers.gradleProperty("adventure_api_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

plugins {
    id("com.gradleup.shadow")
}

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    implementation(project(":core"))
    runtimeOnly(project(":source-towny"))
    runtimeOnly(project(":source-poi"))
    runtimeOnly(project(":source-worldguard"))
    runtimeOnly(project(":source-warps"))
    runtimeOnly(project(":source-shops"))
    runtimeOnly(project(":source-banners"))
    runtimeOnly(project(":source-skyblock"))
    runtimeOnly(project(":source-griefprevention"))
    runtimeOnly(project(":source-lands"))
    runtimeOnly(project(":source-husktowns"))
    runtimeOnly(project(":source-factions"))
    runtimeOnly(project(":source-plotsquared"))
    runtimeOnly(project(":map-bluemap"))
    runtimeOnly(project(":map-squaremap"))
    runtimeOnly(project(":map-pl3xmap"))
    runtimeOnly(project(":map-dynmap"))

    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    compileOnly("net.kyori:adventure-api:$adventureApiVersion")
    compileOnly("net.flectone.pulse:api:$flectonePulseApiVersion") { isTransitive = false }

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation(project(":source-towny"))
    testImplementation(project(":source-poi"))
    testImplementation(project(":source-worldguard"))
    testImplementation(project(":source-warps"))
    testImplementation(project(":source-shops"))
    testImplementation(project(":source-banners"))
    testImplementation(project(":source-skyblock"))
    testImplementation(project(":source-griefprevention"))
    testImplementation(project(":source-lands"))
    testImplementation(project(":source-husktowns"))
    testImplementation(project(":source-factions"))
    testImplementation(project(":source-plotsquared"))
    testImplementation(project(":map-bluemap"))
    testImplementation(project(":map-squaremap"))
    testImplementation(project(":map-pl3xmap"))
    testImplementation(project(":map-dynmap"))
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

val pluginVersion = project.version.toString()

tasks.processResources {
    inputs.property("version", pluginVersion)
    filesMatching("plugin.yml") {
        expand("version" to pluginVersion)
    }
}

tasks.jar {
    enabled = false
}

tasks.shadowJar {
    archiveBaseName.set(projectName)
    archiveClassifier.set("")
    filesMatching("META-INF/services/**") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
    mergeServiceFiles()
    exclude("META-INF/maven/**")
    relocate("org.locationtech.jts", "$relocatedPattern.jts")
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}
