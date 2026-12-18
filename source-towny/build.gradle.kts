val paperApiVersion = providers.gradleProperty("paper_api_version").get()
val townyVersion = providers.gradleProperty("towny_version").get()
val adventureApiVersion = providers.gradleProperty("adventure_api_version").get()
val placeholderApiVersion = providers.gradleProperty("placeholderapi_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.glaremasters.me/repository/towny/") {
        content { includeGroup("com.palmergames.bukkit.towny") }
    }
    maven("https://repo.extendedclip.com/releases/") {
        content { includeGroup("me.clip") }
    }
}

dependencies {
    api(project(":core"))
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    compileOnly("com.palmergames.bukkit.towny:towny:$townyVersion") { isTransitive = false }
    compileOnly("net.kyori:adventure-api:$adventureApiVersion")
    compileOnly("me.clip:placeholderapi:$placeholderApiVersion") { isTransitive = false }

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation("com.palmergames.bukkit.towny:towny:$townyVersion") { isTransitive = false }
    testImplementation("net.kyori:adventure-api:$adventureApiVersion")
    testImplementation("me.clip:placeholderapi:$placeholderApiVersion") { isTransitive = false }
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
