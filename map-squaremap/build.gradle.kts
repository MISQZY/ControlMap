val paperApiVersion = providers.gradleProperty("paper_api_version").get()
val squaremapApiVersion = providers.gradleProperty("squaremap_api_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    api(project(":core"))
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    compileOnly("xyz.jpenilla:squaremap-api:$squaremapApiVersion")

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation("xyz.jpenilla:squaremap-api:$squaremapApiVersion")
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
