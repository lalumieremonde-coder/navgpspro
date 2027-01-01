plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "fr.navgps.app"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "fr.navgps.pro"
        minSdk = 26
        targetSdk = 35
        versionCode = 38
        versionName = "1.11.1"
        // URL du catalogue de régions (modifiable aussi dans les Réglages de l'application).
        buildConfigField("String", "DEFAULT_CATALOG_URL", "\"\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += listOf(
                "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
                "META-INF/*.kotlin_module", "META-INF/versions/**", "META-INF/INDEX.LIST",
                "module-info.class",
            )
        }
        jniLibs { useLegacyPackaging = true }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    androidResources { noCompress += listOf("pbf", "onnx") }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")

    // Jetpack / Compose
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // Carte : MapLibre Native (libre, sans clé), tuiles vectorielles PMTiles hors ligne
    implementation("org.maplibre.gl:android-sdk:13.8.0")
    // Android Auto (écran de la voiture) : bibliothèque Car App, modèle « navigation »
    implementation("androidx.car.app:app:1.7.0")

    // Routage hors ligne : Valhalla (valhalla-mobile, MIT), sur des tuiles préparées chaque semaine sur GitHub.
    implementation("io.github.rallista:valhalla-mobile:0.6.6")

    // Lecture des fichiers OpenStreetMap (.osm.pbf) pour l'index de recherche et les carrefours :
    // lecteur de GraphHopper 5.3 (le routage GraphHopper n'est plus utilisé dans NavGPS Pro).
    implementation("com.graphhopper:graphhopper-core:5.3") {
        exclude(group = "ch.qos.logback")
        exclude(group = "org.apache.xmlgraphics")
        exclude(group = "com.fasterxml.jackson.dataformat", module = "jackson-dataformat-xml")
    }
    implementation("org.slf4j:slf4j-android:1.7.36")

    // Téléchargements et décompression
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.apache.commons:commons-compress:1.27.1")

    // Voix neuronales Piper via sherpa-onnx (AAR placé dans app/libs par tools/fetch_sherpa_onnx.sh).
    // IMPORTANT : rester en 1.x (espeak-ng intégré). La 2.x a retiré espeak-ng : les voix Piper y sont muettes.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.xerial:sqlite-jdbc:3.47.1.0")

    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar", "*.jar"))))
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
