plugins {
    `maven-publish`
}

val jtsCoreVersion = providers.gradleProperty("jts_core_version").get()
val paperApiVersion = providers.gradleProperty("paper_api_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    implementation("org.locationtech.jts:jts-core:$jtsCoreVersion")
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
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
