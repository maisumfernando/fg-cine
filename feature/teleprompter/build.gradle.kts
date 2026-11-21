plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.fgcine.feature.teleprompter"
    buildFeatures {
        compose = true
    }
    // O modelo de voz em português fica na raiz do projeto (modelos/vosk) e entra no APK como asset.
    sourceSets {
        getByName("main") {
            assets.directories.add(rootProject.file("modelos/vosk").path)
        }
    }
    androidResources {
        // Os arquivos do modelo são copiados para o armazenamento do app na primeira vez: sem compressão, a cópia é mais rápida.
        noCompress += listOf("mdl", "fst", "mat", "dubm", "ie", "int", "conf", "stats", "txt")
    }
}

dependencies {
    api(project(":designsystem"))
    implementation(project(":core:audio"))
    implementation(project(":core:help"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.vosk.android)
    implementation(libs.pdfbox.android) {
        // A Bouncy Castle só serve para PDFs protegidos por senha, que o app avisa que não abre.
        exclude(group = "org.bouncycastle")
    }

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // As frases dos comandos de voz da câmera, para o teste com voz de verdade.
    androidTestImplementation(project(":feature:video"))
}
