// Préparation des données d'une région sur GitHub Actions (index de recherche, carrefours, carte, relief).
// Réutilise le code de l'application (sans Android) pour produire exactement les mêmes fichiers.
plugins {
    kotlin("jvm") version "2.3.0"
    kotlin("plugin.serialization") version "2.3.0"
    application
}
repositories { mavenCentral() }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

val app = "../../app/src/main/java/fr/navgps/app"
sourceSets["main"].kotlin.srcDirs("src/main/kotlin")
sourceSets["main"].kotlin.srcDir(file(app))
sourceSets["main"].kotlin.include(
    "fr/navgps/tools/**",
    "core/Geo.kt",
    "regionbuild/JunctionBuild.kt", "regionbuild/SearchIndexBuild.kt", "regionbuild/PbfTools.kt",
    "regionbuild/Pmtiles.kt", "regionbuild/HttpRangeSource.kt", "regionbuild/TerrainBuild.kt", "regionbuild/OsmChange.kt",
    "search/TextNormalize.kt",
)

dependencies {
    // DOIT être la même version que celle de l'application (app/build.gradle.kts)
    implementation("com.graphhopper:graphhopper-core:5.3") { isTransitive = false }
    // Seules dépendances de GraphHopper utiles à la lecture des .osm.pbf
    implementation("com.graphhopper:graphhopper-web-api:5.3") { isTransitive = false }
    implementation("com.carrotsearch:hppc:0.8.1")
    implementation("org.openstreetmap.osmosis:osmosis-osm-binary:0.47.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.xerial:sqlite-jdbc:3.47.1.0")
    // Annotations @Serializable du code de l'application (LatLon…)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.slf4j:slf4j-simple:1.7.36")
}
application {
    mainClass.set("fr.navgps.tools.RegionPackKt")
    applicationDefaultJvmArgs = listOf("-Xmx10g")
}
