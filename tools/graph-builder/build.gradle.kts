plugins {
    java
    application
}
repositories { mavenCentral() }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
dependencies {
    // DOIT être la même version que celle de l'application (app/build.gradle.kts)
    implementation("com.graphhopper:graphhopper-core:5.3")
    implementation("org.slf4j:slf4j-simple:1.7.36")
}
application {
    mainClass.set("fr.navgps.tools.GraphBuilder")
    applicationDefaultJvmArgs = listOf("-Xmx8g")
}
