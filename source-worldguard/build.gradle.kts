val spigotVersion = providers.gradleProperty("spigot_version").get()
val worldguardVersion = providers.gradleProperty("worldguard_version").get()
val junitBomVersion = providers.gradleProperty("junit_bom_version").get()

repositories {
    maven("https://hub.spigotmc.org/nexus/content/repositories/snapshots/") {
        content { includeGroup("org.spigotmc") }
    }
    maven("https://maven.enginehub.org/repo/") {
        content {
            includeGroupByRegex("com\\.sk89q(\\..+)?")
            includeGroup("io.papermc")
        }
    }
}

dependencies {
    api(project(":core"))
    compileOnly("org.spigotmc:spigot-api:$spigotVersion")
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:$worldguardVersion") {
        exclude(group = "com.google.guava")
        exclude(group = "com.google.code.gson")
        exclude(group = "org.bukkit")
        exclude(group = "org.spigotmc")
    }

    testImplementation("org.spigotmc:spigot-api:$spigotVersion")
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
