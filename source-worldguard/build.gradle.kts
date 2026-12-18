val paperApiVersion = providers.gradleProperty("paper_api_version").get()
val worldguardVersion = providers.gradleProperty("worldguard_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.enginehub.org/repo/") {
        content {
            includeGroupByRegex("com\\.sk89q(\\..+)?")
            includeGroup("io.papermc")
        }
    }
}

dependencies {
    api(project(":core"))
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:$worldguardVersion") {
        exclude(group = "com.google.guava")
        exclude(group = "com.google.code.gson")
        exclude(group = "org.bukkit")
        exclude(group = "org.spigotmc")
    }

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation("com.sk89q.worldguard:worldguard-bukkit:$worldguardVersion") {
        exclude(group = "com.google.guava")
        exclude(group = "com.google.code.gson")
        exclude(group = "org.bukkit")
        exclude(group = "org.spigotmc")
    }
    testImplementation(platform("org.junit:junit-bom:$junitBomVersion"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
