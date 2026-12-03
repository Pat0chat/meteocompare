plugins {
    id("com.android.test")
}

android {
    namespace = "com.meteocompare.benchmark"
    compileSdk = 36

    defaultConfig {
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
    // Les Macrobenchmarks pilotent l'app depuis leur propre processus.
    experimentalProperties["android.experimental.self-instrumenting"] = true

    buildTypes {
        create("benchmark") {
            // Le processus de test lui-même peut être debuggable.
            isDebuggable = true
            // Une variante personnalisée n’hérite pas automatiquement de la signature debug.
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// AGP 9 : ne pas utiliser variantFilter.
androidComponents {
    beforeVariants(
        selector().withBuildType("debug")
    ) { variant ->
        variant.enable = false
    }
}

// Contournement AGP 9.4 : ce contrôle de mapping est destiné aux tests
// instrumentant le processus de l'app, pas aux Macrobenchmarks auto-instrumentés.
// Voir https://issuetracker.google.com/issues/219002669 (commentaire 43).
// Ne pas désactiver R8 dans :app ni les autres contrôles Gradle.
tasks.matching { it.name == "checkTestedAppObfuscationBenchmark" }.configureEach {
    enabled = false
}

dependencies {
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.4.0")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.5.0")
}
