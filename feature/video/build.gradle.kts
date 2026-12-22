plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.fgcine.feature.video"
    buildFeatures {
        compose = true
    }
}

dependencies {
    api(project(":designsystem"))
    api(project(":core:capabilities"))
    implementation(project(":core:camera"))
    implementation(project(":core:pipeline"))
    implementation(project(":core:encoder"))
    implementation(project(":core:audio"))
    api(project(":core:color"))
    implementation(project(":core:storage"))
    implementation(project(":core:ml"))
    implementation(project(":core:thermal"))
    api(project(":core:monitor"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
