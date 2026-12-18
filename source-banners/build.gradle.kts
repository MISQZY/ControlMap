val paperApiVersion = providers.gradleProperty("paper_api_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()
val sqliteJdbcVersion = providers.gradleProperty("sqlite_jdbc_version").get()

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    api(project(":core"))
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation("org.xerial:sqlite-jdbc:$sqliteJdbcVersion")
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
