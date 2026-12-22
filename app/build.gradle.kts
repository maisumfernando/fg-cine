import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.fgcine.app"

    defaultConfig {
        applicationId = "com.fgcine.app"
        versionCode = 21
        versionName = "0.7.2"
    }

    signingConfigs {
        if (keystoreProperties.containsKey("storeFile")) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // A sonda lê chaves e classes por reflexão: sem R8 nada some do APK nesta fase.
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
            // A entrega é para celulares de 64 bits (o Pura 80 Pro é arm64): as bibliotecas nativas do
            // reconhecimento de voz para outros processadores só aumentariam o APK em 30 MB. O debug, usado
            // no emulador x86_64, continua com todas.
            ndk { abiFilters += listOf("arm64-v8a") }
        }

        // Para usar no próprio celular antes de publicar: igual ao de distribuição, no nome e no ícone, mas com a assinatura de
        // depuração e outro identificador. Assim ele se instala ao lado do app oficial, sem mexer nos arquivos dele.
        create("ensaio") {
            initWith(getByName("release"))
            applicationIdSuffix = ".teste"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
    }

    // O perfil medido no Pura 80 Pro: os testes de tela mostram com ele o app como fica naquele celular.
    sourceSets.getByName("androidTest").assets.srcDir(rootProject.file("core/capabilities/src/test/resources"))
}

dependencies {
    implementation(project(":feature:video"))
    implementation(project(":designsystem"))
    implementation(project(":core:capabilities"))
    implementation(project(":core:help"))
    implementation(project(":core:audio"))
    implementation(project(":core:camera"))
    implementation(project(":core:color"))
    implementation(project(":core:pipeline"))
    implementation(project(":core:storage"))
    implementation(project(":core:thermal"))
    implementation(project(":feature:teleprompter"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)

    androidTestImplementation(project(":core:ml"))
    androidTestImplementation(project(":core:encoder"))
    androidTestImplementation(project(":core:monitor"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
}
